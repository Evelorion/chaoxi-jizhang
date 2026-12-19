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
import com.aline.jier.jier.model.ExpenseMood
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
    val mood: ExpenseMood = ExpenseMood.none,
    val inferredFields: Set<String> = emptySet(),
    val isRealTransaction: Boolean = true,
)

object ClassificationEngine {

    const val AUTO_MERGE_THRESHOLD = 90
    const val BASE_MERGE_WINDOW_MS = 180_000L
    const val MAX_LEARNED_DELAY_MS = 300_000L

    private val shoppingSources = setOf("taobao", "jd", "pinduoduo", "xianyu")
    private val channelSources = setOf("wechat", "alipay", "googlePay", "wallet")
    private val platformOrAcquirerBrands = setOf(
        "淘宝", "京东", "拼多多", "闲鱼", "美团", "饿了么", "支付宝", "腾讯", "微信", "微信支付",
    )

    fun effectiveMergeWindowMs(book: LedgerBook, source: String): Long {
        val learned = (book.captureDelayProfile[source] ?: 0).toLong().coerceIn(0L, MAX_LEARNED_DELAY_MS)
        return maxOf(BASE_MERGE_WINDOW_MS, learned)
    }

    // Specific verticals are ordered BEFORE generic food/shopping so "美团打车/美团买药/美团酒店/美团电影" hit the exact vertical first!
    private val categoryKeywords: List<Pair<String, List<String>>> = listOf(
        "health" to listOf("美团买药", "京东健康", "京东大药房", "医院", "药店", "药房", "诊所", "挂号", "体检", "牙科", "医疗", "医保"),
        "mobility" to listOf("滴滴", "高德打车", "美团打车", "美团单车", "曹操出行", "t3出行", "哈啰", "单车", "打车", "网约车", "地铁", "港铁", "八达通", "公交", "高铁", "火车", "12306", "机票", "航空", "停车", "加油", "中石化", "中石油", "特来电", "星星充电", "充电桩", "高速", "etc"),
        "travel" to listOf("酒店", "民宿", "携程", "去哪儿", "飞猪", "景区", "门票", "度假"),
        "housing" to listOf("房租", "水费", "自来水", "电费", "国家电网", "网上国网", "南方电网", "燃气", "物业", "宽带", "话费", "中国移动", "中国联通", "中国电信", "联通", "电信"),
        "entertainment" to listOf("电影", "影院", "游戏", "steam", "网易云", "qq音乐", "爱奇艺", "腾讯视频", "优酷", "哔哩哔哩", "ktv", "密室", "剧本杀"),
        "digital" to listOf("云服务", "icloud", "apple", "app store", "google play", "自动续费", "会员", "服务器", "域名", "chatgpt", "claude"),
        "fitness" to listOf("健身", "瑜伽", "游泳", "球馆", "羽毛球", "网球", "迪卡侬", "运动"),
        "pets" to listOf("宠物", "猫粮", "狗粮", "猫砂", "宠物医院"),
        "education" to listOf("书店", "课程", "教育", "培训", "学费", "考试", "报名", "得到", "知乎"),
        "family" to listOf("母婴", "亲子", "家政", "父母", "孩子", "宝宝"),
        "food" to listOf("美团外卖", "饿了么", "麦当劳", "肯德基", "汉堡王", "必胜客", "达美乐", "赛百味", "塔斯汀", "萨莉亚", "海底捞", "吉野家", "食其家", "大家乐", "大快活", "太兴", "谭仔", "老乡鸡", "真功夫", "外婆家", "费大厨", "太二", "星巴克", "瑞幸", "库迪", "manner", "tims", "喜茶", "奈雪", "霸王茶姬", "蜜雪冰城", "茶百道", "古茗", "茶颜悦色", "一点点", "好利来", "鲍师傅", "7-eleven", "全家便利", "罗森", "美宜佳", "盒马", "叮咚买菜", "朴朴", "餐", "饭", "奶茶", "咖啡", "食堂", "烧烤", "火锅", "面馆", "粉", "外卖", "水果"),
        "shopping" to listOf("山姆", "沃尔玛", "开市客", "永辉", "大润发", "胖东来", "百佳", "惠康", "屈臣氏", "万宁", "名创优品", "优衣库", "无印良品", "宜家", "唯品会", "得物", "顺丰", "淘宝", "天猫", "京东", "拼多多", "闲鱼", "百货", "服饰", "鞋", "数码", "日用品", "超市", "快递"),
    )

    // Single-vertical canonical brands with deterministic categories (<3ms zero-LLM fast path when no cross-app shopping companion exists)
    private val unambiguousBrandCategories: Map<String, String> = mapOf(
        "麦当劳" to "food", "肯德基" to "food", "汉堡王" to "food", "必胜客" to "food",
        "达美乐" to "food", "赛百味" to "food", "塔斯汀" to "food", "萨莉亚" to "food",
        "海底捞" to "food", "吉野家" to "food", "食其家" to "food", "大家乐" to "food",
        "大快活" to "food", "太兴" to "food", "谭仔" to "food", "老乡鸡" to "food",
        "真功夫" to "food", "外婆家" to "food", "费大厨" to "food", "太二酸菜鱼" to "food",
        "星巴克" to "food", "瑞幸咖啡" to "food", "库迪咖啡" to "food", "Manner咖啡" to "food",
        "Tims咖啡" to "food", "太平洋咖啡" to "food", "喜茶" to "food", "奈雪的茶" to "food",
        "霸王茶姬" to "food", "蜜雪冰城" to "food", "茶百道" to "food", "古茗" to "food",
        "茶颜悦色" to "food", "一点点" to "food", "好利来" to "food", "鲍师傅" to "food",
        "美团外卖" to "food", "饿了么" to "food", "盒马" to "food", "叮咚买菜" to "food", "朴朴超市" to "food",
        "7-ELEVEN" to "food", "全家便利店" to "food", "罗森" to "food", "OK便利店" to "food", "美宜佳" to "food",
        "滴滴出行" to "mobility", "高德打车" to "mobility", "美团打车" to "mobility", "美团单车" to "mobility",
        "曹操出行" to "mobility", "T3出行" to "mobility", "哈啰出行" to "mobility", "港铁" to "mobility",
        "八达通" to "mobility", "12306铁路" to "mobility", "中石化" to "mobility", "中石油" to "mobility",
        "特来电" to "mobility", "星星充电" to "mobility",
        "美团买药" to "health", "京东健康" to "health",
        "中国移动" to "housing", "中国联通" to "housing", "中国电信" to "housing",
        "国家电网" to "housing", "南方电网" to "housing",
        "山姆/沃尔玛" to "shopping", "开市客" to "shopping", "永辉超市" to "shopping", "大润发" to "shopping",
        "胖东来" to "shopping", "百佳超市" to "shopping", "惠康超市" to "shopping", "屈臣氏" to "shopping",
        "万宁" to "shopping", "名创优品" to "shopping", "优衣库" to "shopping", "无印良品" to "shopping",
        "宜家" to "shopping", "唯品会" to "shopping", "得物" to "shopping", "顺丰速运" to "shopping",
        "迪卡侬" to "fitness",
        "携程" to "travel",
        "Steam" to "entertainment", "哔哩哔哩" to "entertainment",
        "Apple" to "digital",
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
            if (capture.scenario == "refund" || haystack.contains("退款") || haystack.contains("退回")) {
                // Refund entry: match original merchant's expense category if recognizable, otherwise fallback cleanly
                val canonical = MerchantCanonicalizer.canonicalize(capture.merchant, capture.rawBody)
                unambiguousBrandCategories[canonical]?.let { brandCat ->
                    return RuleClassificationVerdict(categoryId = brandCat, confident = true)
                }
            }
            val (cat, isConfident) = when {
                haystack.contains("工资") || haystack.contains("薪资") || haystack.contains("发薪") || haystack.contains("代发") -> "salary" to true
                haystack.contains("奖金") || haystack.contains("年终奖") || haystack.contains("报销") || haystack.contains("补贴") -> "bonus" to true
                haystack.contains("副业") || haystack.contains("兼职") || haystack.contains("劳务") || haystack.contains("稿费") -> "freelance" to true
                haystack.contains("投资") || haystack.contains("分红") || haystack.contains("理财") || haystack.contains("利息") || haystack.contains("收益") -> "investment" to true
                else -> "salary" to false
            }
            return RuleClassificationVerdict(categoryId = cat, confident = isConfident)
        }

        val canonicalBrand = MerchantCanonicalizer.canonicalize(capture.merchant, capture.rawBody)
        unambiguousBrandCategories[canonicalBrand]?.let { brandCat ->
            return RuleClassificationVerdict(
                categoryId = brandCat,
                 confident = true,
            )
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

    fun captureCorrelationScore(
        entry: LedgerEntry,
        capture: LedgerCapture,
        learnedWindowMs: Long = BASE_MERGE_WINDOW_MS,
    ): Int {
        if (entry.autoProfileId >= 0 && capture.profileId >= 0 && entry.autoProfileId != capture.profileId) return 0
        if (!entry.currency.equals(capture.currency, ignoreCase = true)) return 0
        if (abs(entry.amount - capture.amount) >= 0.01) return 0

        // 防“同价不同店”误并：若两边都有明确且互斥的具体消费品牌名（如 19:20 麦当劳 ¥20 vs 19:20:25 罗森 ¥20），绝不合并
        val entryBrand = MerchantCanonicalizer.canonicalize(entry.merchant)
            .takeIf { it.isNotBlank() && !isGenericEntryLabel(it) && it !in platformOrAcquirerBrands }
        val captureBrand = MerchantCanonicalizer.canonicalize(capture.merchant)
            .takeIf { it.isNotBlank() && !isGenericEntryLabel(it) && it !in platformOrAcquirerBrands }
        if (entryBrand != null && captureBrand != null &&
            !entryBrand.equals(captureBrand, ignoreCase = true) &&
            !entryBrand.contains(captureBrand, ignoreCase = true) &&
            !captureBrand.contains(entryBrand, ignoreCase = true)
        ) {
            return 0
        }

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
            diffMs <= maxOf(180_000L, learnedWindowMs) -> 25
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
                mood = if (old.mood == ExpenseMood.none && aiFields != null && aiFields.mood != ExpenseMood.none) aiFields.mood else old.mood,
                tags = (old.tags + tags).distinct(),
                inferredFields = old.inferredFields + inferred,
            )
            entries[mergeIdx] = merged
        } else {
            val resolvedMood = aiFields?.mood ?: ExpenseMood.none
            if (resolvedMood != ExpenseMood.none) inferred += "mood"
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
                mood = resolvedMood,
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

        // Update learning stats: path share, template trust, merchant cache, delay profile & sequence
        val pathStats = book.capturePathStats.toMutableMap()
        pathStats[usedPathKey] = (pathStats[usedPathKey] ?: 0) + 1

        val templates = book.captureTemplates.toMutableMap()
        val skel = captureSkeleton(capture)
        val prevTpl = templates[skel]
        templates[skel] = if (prevTpl == null) {
            CaptureTemplate(categoryId = resolvedCategoryId, hits = 1, misses = 0)
        } else if (prevTpl.categoryId == resolvedCategoryId) {
            prevTpl.copy(hits = prevTpl.hits + 1)
        } else {
            prevTpl.copy(categoryId = resolvedCategoryId, hits = prevTpl.hits + 1, misses = prevTpl.misses + 1)
        }

        val merchantCats = book.merchantCategories.toMutableMap()
        if (resolvedMerchant.isNotBlank() && !isGenericEntryLabel(resolvedMerchant) && !needsReview && type == EntryType.expense) {
            val canonicalKey = MerchantCanonicalizer.canonicalize(resolvedMerchant).ifBlank { resolvedMerchant }
            merchantCats[canonicalKey] = resolvedCategoryId
        }

        val delayProfile = book.captureDelayProfile.toMutableMap()
        val captureSeq = book.captureSequence.toMutableMap()
        if (mergeIdx >= 0 && existingIdx < 0) {
            val previousEntry = book.entries[mergeIdx]
            if (previousEntry.autoPostedAtMillis > 0L && capture.postedAtMillis > 0L) {
                val deltaMs = abs(capture.postedAtMillis - previousEntry.autoPostedAtMillis)
                    .coerceAtMost(MAX_LEARNED_DELAY_MS)
                    .toInt()
                val prevSource = sourceFromEntry(previousEntry)
                val (earlierSource, laterSource) = if (previousEntry.autoPostedAtMillis <= capture.postedAtMillis) {
                    prevSource to capture.source
                } else {
                    capture.source to prevSource
                }
                if (deltaMs > 0) {
                    delayProfile[laterSource] = maxOf(delayProfile[laterSource] ?: 0, deltaMs)
                }
                if (earlierSource != laterSource && earlierSource.isNotBlank() && laterSource.isNotBlank()) {
                    val seqKey = "$earlierSource>$laterSource"
                    captureSeq[seqKey] = (captureSeq[seqKey] ?: 0) + 1
                }
            }
        }

        val linked = linkRefundBindings(entries)
        return book.copy(
            entries = linked,
            capturePathStats = pathStats,
            captureTemplates = templates,
            merchantCategories = merchantCats,
            captureDelayProfile = delayProfile,
            captureSequence = captureSeq,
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
        val windowMs = effectiveMergeWindowMs(book, capture.source)

        // Strategy 1: Unique exact mergeKey + currency + amount match within 10 minutes
        if (capture.mergeKey.isNotBlank()) {
            val exactMatches = entries.mapIndexedNotNull { idx, entry ->
                if (!entry.autoCaptured) return@mapIndexedNotNull null
                if (entry.autoMergeKey != capture.mergeKey) return@mapIndexedNotNull null
                if (!entry.currency.equals(capture.currency, ignoreCase = true)) return@mapIndexedNotNull null
                if (abs(entry.amount - capture.amount) >= 0.01) return@mapIndexedNotNull null
                if (abs(entry.autoPostedAtMillis - capture.postedAtMillis) > maxOf(windowMs, 10 * 60 * 1000L)) return@mapIndexedNotNull null
                idx
            }
            if (exactMatches.size == 1) return exactMatches.single()
        }

        // Strategy 1.5 & 2: Correlation score >= 90; refuse to merge if multiple candidates tie at top score (宁可不合并，不要错合并)
        val candidates = entries.mapIndexedNotNull { idx, entry ->
            if (!entry.autoCaptured) return@mapIndexedNotNull null
            if (abs(entry.autoPostedAtMillis - capture.postedAtMillis) > windowMs) return@mapIndexedNotNull null
            val score = captureCorrelationScore(entry, capture, learnedWindowMs = windowMs)
            if (score >= AUTO_MERGE_THRESHOLD) idx to score else null
        }
        if (candidates.isEmpty()) return -1
        if (candidates.size == 1) return candidates.single().first

        val maxScore = candidates.maxOf { it.second }
        val topCandidates = candidates.filter { it.second == maxScore }
        return if (topCandidates.size == 1) topCandidates.single().first else -1
    }

    private fun entryTimestampMillis(entry: LedgerEntry): Long {
        if (entry.autoPostedAtMillis > 0L) return entry.autoPostedAtMillis
        return runCatching { Instant.parse(entry.occurredAt).toEpochMilli() }
            .getOrElse {
                entry.occurredLocalDateTime().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }
    }

    private fun isRefundCandidate(entry: LedgerEntry): Boolean {
        if (entry.type != EntryType.income || entry.amount <= 0.0) return false
        return entry.title.contains("退款") ||
            entry.title.contains("退货") ||
            entry.title.contains("退回") ||
            entry.note.contains("退款") ||
            entry.note.contains("退货") ||
            entry.tags.any { it.contains("退款") || it.contains("退货") }
    }

    private fun refundAffinityScore(expense: LedgerEntry, refund: LedgerEntry, deltaMs: Long): Int {
        var score = 0
        val expMerchant = MerchantCanonicalizer.groupKey(expense).lowercase()
        val refMerchant = MerchantCanonicalizer.canonicalize(refund.merchant, "${refund.title} ${refund.note}").lowercase()
        val genericChannels = setOf("微信", "微信支付", "支付宝", "银行", "银行卡", "钱包", "其他应用", "腾讯")

        if (expMerchant.isNotBlank() && refMerchant.isNotBlank() &&
            expMerchant !in genericChannels && refMerchant !in genericChannels &&
            (expMerchant == refMerchant || expMerchant.contains(refMerchant) || refMerchant.contains(expMerchant))
        ) {
            score += 50
        }

        val platforms = listOf("淘宝", "天猫", "京东", "拼多多", "闲鱼", "美团", "饿了么", "抖音", "携程")
        val expText = "${expense.title} ${expense.merchant} ${expense.note} ${expense.sourceLabel} ${expense.tags.joinToString(" ")}"
        val refText = "${refund.title} ${refund.merchant} ${refund.note} ${refund.sourceLabel} ${refund.tags.joinToString(" ")}"
        if (platforms.any { p -> expText.contains(p) && refText.contains(p) }) {
            score += 35
        }

        if (expense.channel == refund.channel && expense.channel != PaymentChannel.other) {
            score += 15
        }
        if (expense.fundingAccount.isNotBlank() && refund.fundingAccount.isNotBlank() &&
            expense.fundingAccount.takeLast(4) == refund.fundingAccount.takeLast(4)
        ) {
            score += 20
        }

        score += when {
            deltaMs <= 24L * 3600 * 1000 -> 15
            deltaMs <= 7L * 24 * 3600 * 1000 -> 10
            deltaMs <= 30L * 24 * 3600 * 1000 -> 5
            else -> 0
        }
        return score
    }

    /**
     * 绑定全额与部分退款，并幂等重算每笔原支出的 [LedgerEntry.refundedAmount]（从而驱动 [LedgerEntry.netAmount] 净额统计）。
     * - 支持单笔订单的全额退款、单次部分退款与多次分批部分退款；
     * - 若关联退款被删除或修改金额，会自动清理失效关联并重算净额。
     */
    fun linkRefundBindings(entries: List<LedgerEntry>): List<LedgerEntry> {
        if (entries.isEmpty()) return entries
        val list = entries.toMutableList()
        val byId = list.associateBy { it.id }
        val ninetyDaysMs = 90L * 24 * 3600 * 1000

        // Map: refundId -> targetExpenseId
        val refundToExpense = LinkedHashMap<String, String>()
        val refundedSoFar = HashMap<String, Double>()

        // 1. Preserve existing valid bindings first (respecting remaining refundable balance)
        for (entry in list) {
            if (entry.type != EntryType.income || entry.linkedRefundEntryIds.isEmpty()) continue
            val targetId = entry.linkedRefundEntryIds.firstOrNull { id ->
                val target = byId[id]
                target != null && target.type == EntryType.expense && target.currency.equals(entry.currency, ignoreCase = true)
            } ?: continue
            val target = byId.getValue(targetId)
            val already = refundedSoFar[targetId] ?: 0.0
            if (already + entry.amount <= target.amount + 0.01) {
                refundToExpense[entry.id] = targetId
                refundedSoFar[targetId] = already + entry.amount
            }
        }

        // 2. Match unbound refund entries (chronologically so sequential partial refunds bind cleanly)
        val unboundRefundIndices = list.indices
            .filter { idx -> isRefundCandidate(list[idx]) && list[idx].id !in refundToExpense }
            .sortedBy { idx -> entryTimestampMillis(list[idx]) }

        for (refundIdx in unboundRefundIndices) {
            val refund = list[refundIdx]
            val refundMs = entryTimestampMillis(refund)

            var bestExpenseId: String? = null
            var bestScore = Int.MIN_VALUE

            for (candidate in list) {
                if (candidate.type != EntryType.expense) continue
                if (!candidate.currency.equals(refund.currency, ignoreCase = true)) continue
                val expMs = entryTimestampMillis(candidate)
                val deltaMs = refundMs - expMs
                if (deltaMs !in -60_000L..ninetyDaysMs) continue

                val already = refundedSoFar[candidate.id] ?: 0.0
                val remaining = candidate.amount - already
                if (remaining < 0.01 || refund.amount > remaining + 0.01) continue

                val isExactMatch = abs(candidate.amount - refund.amount) < 0.01 || abs(remaining - refund.amount) < 0.01
                val affinity = refundAffinityScore(candidate, refund, deltaMs.coerceAtLeast(0L))

                // Partial refunds require explicit merchant/platform/card affinity (>= 30) to prevent false binding
                if (!isExactMatch && affinity < 30) continue

                val totalScore = (if (isExactMatch) 60 else 0) + affinity
                if (totalScore > bestScore) {
                    bestScore = totalScore
                    bestExpenseId = candidate.id
                }
            }

            if (bestExpenseId != null) {
                refundToExpense[refund.id] = bestExpenseId
                refundedSoFar[bestExpenseId] = (refundedSoFar[bestExpenseId] ?: 0.0) + refund.amount
            }
        }

        // 3. Rebuild deterministic bidirectional links and refundedAmount on every entry
        val expenseToRefunds = HashMap<String, MutableList<String>>()
        for ((refundId, expenseId) in refundToExpense) {
            expenseToRefunds.getOrPut(expenseId) { mutableListOf() }.add(refundId)
        }

        return list.map { entry ->
            when (entry.type) {
                EntryType.expense -> {
                    val refundIds = expenseToRefunds[entry.id].orEmpty().distinct()
                    val totalRefunded = refundIds
                        .sumOf { id -> byId[id]?.amount ?: 0.0 }
                        .coerceIn(0.0, entry.amount)
                    if (refundIds == entry.linkedRefundEntryIds && abs(totalRefunded - entry.refundedAmount) < 1e-6) {
                        entry
                    } else {
                        entry.copy(
                            linkedRefundEntryIds = refundIds,
                            refundedAmount = totalRefunded,
                        )
                    }
                }
                EntryType.income -> {
                    val boundTarget = refundToExpense[entry.id]
                    val expectedLinks = if (boundTarget != null) listOf(boundTarget) else emptyList()
                    if (expectedLinks == entry.linkedRefundEntryIds && entry.refundedAmount == 0.0) {
                        entry
                    } else {
                        entry.copy(
                            linkedRefundEntryIds = expectedLinks,
                            refundedAmount = 0.0,
                        )
                    }
                }
                EntryType.transfer -> entry
            }
        }
    }

    fun learnFromUserCategoryEdit(
        book: LedgerBook,
        entry: LedgerEntry,
        newCategoryId: String,
        previousCategoryId: String? = null,
    ): LedgerBook {
        val oldCategory = previousCategoryId
            ?: book.entries.firstOrNull { it.id == entry.id }?.categoryId
            ?: entry.categoryId
        val merchantCats = book.merchantCategories.toMutableMap()
        if (entry.merchant.isNotBlank() && !isGenericEntryLabel(entry.merchant)) {
            val canonicalKey = MerchantCanonicalizer.canonicalize(entry.merchant, entry.title).ifBlank { entry.merchant.trim() }
            merchantCats[canonicalKey] = newCategoryId
            if (canonicalKey != entry.merchant.trim()) {
                merchantCats[entry.merchant.trim()] = newCategoryId
            }
        }

        // 若用户修正了自动记账分类，对应来源下原分类模板记一次 miss，立即解除错误可信状态（防“学歪”）
        val templates = book.captureTemplates.toMutableMap()
        if (entry.autoCaptured && oldCategory != newCategoryId) {
            val entrySource = sourceFromEntry(entry)
            val prefix = "$entrySource|${entry.type.name}|"
            for ((skel, tpl) in book.captureTemplates) {
                if (skel.startsWith(prefix) && tpl.categoryId == oldCategory) {
                    templates[skel] = tpl.copy(misses = tpl.misses + 1)
                }
            }
        }

        val updatedEntries = book.entries.map { existing ->
            if (existing.id == entry.id) {
                existing.copy(
                    categoryId = newCategoryId,
                    tags = existing.tags.filterNot { it == NEEDS_REVIEW_TAG },
                )
            } else existing
        }

        return book.copy(
            entries = updatedEntries,
            merchantCategories = merchantCats,
            captureTemplates = templates,
        )
    }

    fun formatPipelineLearningSummary(book: LedgerBook): String {
        val parts = mutableListOf<String>()
        val stats = book.capturePathStats
        val total = stats.values.sum()
        if (total > 0) {
            val fastCount = (stats["template"] ?: 0) + (stats["cache"] ?: 0) + (stats["rule"] ?: 0)
            val pct = ((fastCount * 100.0) / total).toInt()
            parts += "已处理 $total 条：免模型快路径 $pct%"
        }
        val maxDelay = book.captureDelayProfile.maxByOrNull { it.value }
        if (maxDelay != null && maxDelay.value >= 1_000) {
            val sec = (maxDelay.value / 1000).coerceAtLeast(1)
            parts += "${sourceLabel(maxDelay.key, "")}通知最晚延迟 ${sec} 秒"
        }
        val topSeq = book.captureSequence.filter { it.value >= 2 }.maxByOrNull { it.value }
        if (topSeq != null) {
            val tokens = topSeq.key.split('>')
            if (tokens.size == 2) {
                parts += "常见顺序：${sourceLabel(tokens[0], "")} → ${sourceLabel(tokens[1], "")}（已见 ${topSeq.value} 次）"
            }
        }
        return parts.joinToString(" · ")
    }
}

class AutoCaptureBridge(private val context: Context) {
    fun isNotificationAccessEnabled(): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(':').any { it.contains(context.packageName) }
    }

    fun ensureListenerActiveAndSweep() {
        if (isNotificationAccessEnabled()) {
            com.aline.jier.jier.LedgerNotificationListenerService.ensureBoundAndSweep(context)
        }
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
