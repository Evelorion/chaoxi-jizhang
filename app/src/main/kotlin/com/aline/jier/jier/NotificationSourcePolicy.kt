package com.aline.jier.jier

import android.content.Context
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject

/**
 * 统一的广告 / 营销活动 / 贷款授信 / 非交易噪音识别器。
 * 在「收件入口、规则解析、本地 AI 大脑终审」三层共同复用，避免逻辑重复。
 */
object NotificationPromoFilter {
    private val confirmedExecutionSignals = listOf(
        "已支付",
        "付款成功",
        "支付成功",
        "你已成功付款",
        "你已付款",
        "您已成功付款",
        "扣款成功",
        "已扣款",
        "已扣费",
        "已扣費",
        "已扣賬",
        "已扣账",
        "自动扣款",
        "自动扣费",
        "免密支付",
        "实付",
        "实际支付",
        "实扣",
        "扣款金额",
        "支付金额",
        "消费金额",
        "交易金额",
        "退款金额",
        "到账金额",
        "消费提醒",
        "动账提醒",
        "過數成功",
        "过数成功",
        "轉賬成功",
        "轉帳成功",
        "交易成功",
        "交易完成",
        "收款到账",
        "收款到帳",
        "收钱到账",
        "收錢到帳",
        "已到账",
        "已到帳",
        "成功收款",
        "转账成功",
        "向你转账",
        "向你轉帳",
        "向您转账",
        "向您轉帳",
        "退款成功",
        "退款到账",
        "退款到帳",
        "消费人民币",
        "消費人民幣",
        "支出人民币",
        "支出人民幣",
        "存入人民币",
        "储蓄卡消费",
        "儲蓄卡消費",
        "信用卡消费",
        "信用卡消費",
        "借记卡消费",
        "借記卡消費",
        "扣賬卡消費",
        "已存入",
        "微信支付:",
        "微信支付：",
        "paid successfully",
        "payment successful",
        "you paid",
        "has been debited",
        "has been charged",
        "transaction alert",
        "txn alert",
        "spent hkd",
        "paid hkd",
    )

    private val confirmedExecutionRegex = Regex(
        """(尾号|尾號|ending|尾數)\s*[*\s]*\d{4}.{0,24}(消费|消費|支出|转入|轉入|转出|轉出|入账|入帳|扣款|扣賬|扣账|退款|spent|charged|debited|credited|transaction)|(?<!最高|高达|至高|可领|满|立减|減|返现|抽奖)(?:消费|消費|支出|扣款|实付|实际支付|已支付|已付款)\s*[：:]?\s*(?:人民币|人民幣|RMB|CNY|HK\$|US\$|[¥￥$])?\s*\d+(?:,\d{3})*(?:\.\d{1,2})\s*(?:元|港币|港元|美元)?""",
        RegexOption.IGNORE_CASE,
    )

    private val promoBaitRegex = Regex(
        """(賺高達|赚高达|高達|高达|最高[可领拿賺赚攞送返减減省抽贏赢得值]|至高[可领拿賺赚送返减減]|攞走|拿走|瓜分|邊玩邊賺|边玩边赚|賺回贈|赚回赠|返現|返现|回贈|回赠|迎新優惠|迎新优惠|迎新獎賞|迎新奖赏|簽賬獎賞|簽帳獎賞|狂賞|著數|賺積分|赚积分|現金券|现金券|優惠券|优惠券|代金券|消費券|消费券|滿減|满减|立減|立减|體驗金|体验金|紅包雨|红包雨|免費領|免费领|限時領|限时领|限時搶|限时抢|限時優惠|限时优惠|搶購|抢购|秒殺|秒杀|拼團|拼团|開卡禮|开卡礼|好禮|好礼|抽獎|抽奖|大抽獎|贏取|赢取|大促|狂歡|狂欢|快閃|快闪|簽到領|签到领|邀請好友|邀请好友|邀請得|邀请得|完成.{0,8}任務|完成.{0,8}任务|消費任務|消费任务)""",
        RegexOption.IGNORE_CASE,
    )

    private val loanPromoRegex = Regex(
        """(可借額度|可借额度|授信額度|授信额度|預審批額度|预审批额度|借唄|借呗|微粒貸|微粒贷|備用金|备用金|分期免息|低息借款|日利率|年化利率)""",
        RegexOption.IGNORE_CASE,
    )

    private val englishPromoRegex = Regex(
        """(earn\s+up\s+to|win\s+up\s+to|up\s+to\s+[$€£¥]|claim\s+(?:your|now)|promo\s*code|voucher|cashback\s+(?:reward|task)|flash\s+sale|limited\s+offer|spending\s+mission)""",
        RegexOption.IGNORE_CASE,
    )

    fun hasConfirmedExecution(text: String): Boolean {
        val lower = text.lowercase()
        return confirmedExecutionSignals.any { lower.contains(it.lowercase()) } ||
            confirmedExecutionRegex.containsMatchIn(text)
    }

    fun detectPromoReason(text: String): String? {
        if (text.isBlank()) return null
        if (loanPromoRegex.containsMatchIn(text) && !hasConfirmedExecution(text)) {
            return "贷款/授信广告通知"
        }
        if (hasConfirmedExecution(text)) {
            return null
        }
        if (promoBaitRegex.containsMatchIn(text) || englishPromoRegex.containsMatchIn(text)) {
            return "营销活动/任务返现广告"
        }
        return null
    }

    fun isPromoOrAd(text: String): Boolean = detectPromoReason(text) != null
}

/**
 * 一条通知要不要收、按什么来源收。
 *
 * 这条策略就是"通知抓不全"的修法：
 * - 认识的 App：照常收，来源用登记表里的；
 * - 不认识的 App：只要内容足够像一笔钱（有金额 + 支付动作词），也收，
 *   来源先记成「其他应用」，同时登记到「通知来源」列表里等用户确认；
 * - 用户手动关掉的应用：一条都不收。
 */
object NotificationSourcePolicy {
    const val PREFS_NAME = "jier_notification_sources"
    private const val KEY_DISABLED = "disabled_packages"
    private const val KEY_TRUSTED = "trusted_packages"
    private const val KEY_SEEN = "seen_packages"

    data class Decision(
        val accepted: Boolean,
        val source: String,
        val packageName: String,
        val label: String,
        val known: Boolean,
        val reason: String,
    )

    data class SeenSource(
        val packageName: String,
        val label: String,
        val count: Int,
        val lastSeenMillis: Long,
        val accepted: Boolean,
        val trusted: Boolean,
        val known: Boolean,
    )

    private val strongActions = listOf(
        "付款成功",
        "支付成功",
        "已支付",
        "支付寶",
        "支付宝",
        "微信支付",
        "消费",
        "消費",
        "支出",
        "扣款",
        "扣费",
        "扣費",
        "动账",
        "動賬",
        "实付",
        "自动扣款",
        "免密支付",
        "消费提醒",
        "交易提醒",
        "交易成功",
        "转账",
        "轉帳",
        "轉賬",
        "收款",
        "收钱",
        "收錢",
        "到账",
        "到帳",
        "入账",
        "入帳",
        "退款",
        "已扣费",
        "已扣費",
        "已扣賬",
        "已扣账",
        "過數",
        "过数",
        "轉數快",
        "转数快",
        "交易提示",
        "消費提示",
        "存入",
        "paid",
        "charged",
        "debited",
        "credited",
        "deposited",
        "purchase",
        "payment",
        "refund",
        "transfer",
        "spent",
        "withdrew",
        "transaction",
        "txn alert",
        "fps",
    )

    fun isEnabled(context: Context, packageName: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !stringSet(prefs, KEY_DISABLED).contains(packageName)
    }

    fun setEnabled(context: Context, packageName: String, enabled: Boolean) {
        if (packageName.isBlank()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val disabled = stringSet(prefs, KEY_DISABLED).toMutableSet()
        val trusted = stringSet(prefs, KEY_TRUSTED).toMutableSet()
        if (enabled) {
            disabled -= packageName
            if (!SourceRegistry.isKnown(packageName)) trusted += packageName
        } else {
            disabled += packageName
            trusted -= packageName
        }
        prefs.edit()
            .putStringSet(KEY_DISABLED, disabled)
            .putStringSet(KEY_TRUSTED, trusted)
            .apply()
    }

    fun decide(context: Context, packageName: String, text: String): Decision {
        val known = SourceRegistry.isKnown(packageName)
        val trusted = stringSet(
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            KEY_TRUSTED,
        ).contains(packageName)
        val label = SourceRegistry.labelFor(packageName)

        if (packageName == context.packageName) {
            return Decision(false, SourceRegistry.SOURCE_OTHER_PAY, packageName, label, known, "自己的通知")
        }
        if (!isEnabled(context, packageName)) {
            return Decision(false, SourceRegistry.SOURCE_OTHER_PAY, packageName, label, known, "用户关掉了这个来源")
        }
        if (NotificationPromoFilter.isPromoOrAd(text)) {
            return Decision(false, SourceRegistry.SOURCE_OTHER_PAY, packageName, label, known, "广告/营销推广通知，已过滤")
        }
        val defaultSmsPkg = runCatching { Telephony.Sms.getDefaultSmsPackage(context) }.getOrNull()
        val isDefaultSms = !defaultSmsPkg.isNullOrBlank() && packageName == defaultSmsPkg
        val registered = SourceRegistry.lookup(packageName)
        if (registered != null || isDefaultSms) {
            // 微信 / QQ / 短信（含用户自设默认短信应用）平时包含日常聊天，必须具备支付/银行动账措辞才收；
            // 专属支付/银行/钱包类应用只要像交易或带有金额线索即交由规则+Gemma大脑辨识，避免规则过严漏单。
            val accepted = when {
                isDefaultSms || packageName in messagingPackages || packageName in smsPackages -> looksLikeChatPayment(text)
                packageName in shoppingContextPackages -> looksLikePayment(text) || looksLikeShoppingOrderContext(text)
                else -> looksLikePayment(text) || looksLikeCandidateForAiBrain(text)
            }
            return Decision(
                accepted = accepted,
                source = registered?.source ?: SourceRegistry.SOURCE_BANK,
                packageName = packageName,
                label = registered?.label ?: "默认短信",
                known = true,
                reason = if (accepted) "已登记来源" else "已登记来源，但不像支付通知",
            )
        }
        if (trusted) {
            return Decision(
                accepted = looksLikePayment(text) || looksLikeCandidateForAiBrain(text),
                source = SourceRegistry.SOURCE_OTHER_PAY,
                packageName = packageName,
                label = label,
                known = false,
                reason = "用户信任的未登记应用",
            )
        }
        // 未登记的应用：只有"像一笔钱"才收，避免把聊天、广告全部纳进来。
        val strong = looksLikeStrongPayment(text)
        if (strong) {
            recordSeen(context, packageName, accepted = true)
            return Decision(
                accepted = true,
                source = SourceRegistry.SOURCE_OTHER_PAY,
                packageName = packageName,
                label = label,
                known = false,
                reason = "未登记应用，但内容像一笔支付",
            )
        }
        if (looksLikePayment(text)) {
            recordSeen(context, packageName, accepted = false)
        }
        return Decision(
            accepted = false,
            source = SourceRegistry.SOURCE_OTHER_PAY,
            packageName = packageName,
            label = label,
            known = false,
            reason = "未登记应用，且不像支付通知",
        )
    }

    private val messagingPackages = setOf("com.tencent.mm", "com.tencent.mobileqq")

    private val smsPackages = setOf(
        "com.android.mms",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.huawei.message",
        "com.hihonor.mms",
        "com.coloros.mms",
        "com.oplus.mms",
        "com.oneplus.mms",
        "com.vivo.message",
        "com.evelorion.messages",
        "org.fossify.messages",
    )

    private val shoppingContextPackages = setOf(
        "com.taobao.taobao",
        "com.tmall.wireless",
        "com.jingdong.app.mall",
        "com.xunmeng.pinduoduo",
        "com.taobao.idlefish",
        "com.sankuai.meituan",
    )

    private val shoppingOrderKeywords = listOf(
        "订单", "訂單", "下单", "下單", "拍下", "购买的", "購買的", "订购", "訂購",
        "宝贝", "寶貝", "商品", "店铺", "店鋪", "已发货", "已發貨", "待发货", "待發貨",
        "商家已接单", "已揽收", "已攬收", "拼单成功", "拼單成功",
    )

    private val shoppingPureAdOrNoise = listOf(
        "签到", "簽到", "直播", "推荐", "推薦", "猜你喜欢", "猜你喜歡", "浏览", "瀏覽", "领金币", "領金幣",
    )

    fun looksLikeShoppingOrderContext(text: String): Boolean {
        if (text.isBlank() || NotificationPromoFilter.isPromoOrAd(text)) return false
        val lower = text.lowercase()
        val hasOrderSignal = shoppingOrderKeywords.any { lower.contains(it.lowercase()) }
        val isPureNoise = shoppingPureAdOrNoise.any { lower.contains(it.lowercase()) }
        return hasOrderSignal && !isPureNoise
    }

    private val chatPaymentPhrases = listOf(
        "微信支付",
        "付款成功",
        "支付成功",
        "已支付",
        "扣款成功",
        "已扣款",
        "自动扣款",
        "自动扣费",
        "免密支付",
        "交易提醒",
        "消费提醒",
        "动账提醒",
        "账户变动",
        "消费人民币",
        "支出人民币",
        "储蓄卡",
        "信用卡",
        "借记卡",
        "尾号",
        "尾號",
        "消费金额",
        "扣款金额",
        "交易金额",
        "实付",
        "退款成功",
        "退款到账",
        "退款到帳",
        "转账",
        "轉帳",
        "轉賬",
        "收款",
        "零钱",
        "到账",
        "到帳",
        "入账",
        "入帳",
        "收款码",
        "收款碼",
        "向你转账",
        "向你轉帳",
        "对方已收款",
        "對方已收款",
        "已被接收",
        "已被领取",
    )

    private val bankSmsBracketRegex = Regex("""【[^】]{2,16}(?:银行|銀行|信用卡|支付|银联|銀聯|金融|钱包)】""")
    private val decimalMoneyHintRegex = Regex("""(?:[¥￥$€£]|HK\$|US\$|RMB|CNY|USD|HKD)\s*\d+(?:\.\d{1,2})?|\d+\.\d{2}\s*(?:元|圆|港币|港元|美元)?""")

    private val chatTransferConfirmations = listOf("已被接收", "对方已收款", "對方已收款", "已被领取", "已被領取")

    /** 聊天与短信类 App 专用：必须有支付/银行动账措辞（或银行签名头）且有金额（或属于转账确认）。 */
    fun looksLikeChatPayment(text: String): Boolean {
        if (text.isBlank() || NotificationPromoFilter.isPromoOrAd(text)) return false
        val hasPhrase = chatPaymentPhrases.any { text.contains(it) } || bankSmsBracketRegex.containsMatchIn(text)
        if (!hasPhrase) return false
        if (MoneyParser.extract(text) != null || decimalMoneyHintRegex.containsMatchIn(text)) return true
        return chatTransferConfirmations.any { text.contains(it) }
    }

    /** 专属金融/钱包/银行应用的宽进候选：只要非广告且含金额线索，允许进入收件箱交由本地 Gemma 大脑判定。 */
    fun looksLikeCandidateForAiBrain(text: String): Boolean {
        if (text.isBlank() || NotificationPromoFilter.isPromoOrAd(text)) return false
        return MoneyParser.extract(text) != null || decimalMoneyHintRegex.containsMatchIn(text)
    }

    fun looksLikePayment(text: String): Boolean {
        if (text.isBlank()) return false
        if (NotificationPromoFilter.isPromoOrAd(text)) return false
        val lower = text.lowercase()
        if (strongActions.any { lower.contains(it) }) return true
        // 光有金额数字（例如促销推送中的“$999”）不代表是一笔实际消费，必须具备明确的账务语境词。
        return listOf("余额", "餘額", "尾号", "尾號", "账单", "賬單", "入账", "入帳", "扣费", "扣費", "支出", "转出", "轉出", "转入", "轉入")
            .any { lower.contains(it) }
    }

    /** 有金额、又有明确的收付款动作 —— 未登记应用靠这个判断值不值得收。 */
    fun looksLikeStrongPayment(text: String): Boolean {
        if (text.isBlank()) return false
        if (NotificationPromoFilter.isPromoOrAd(text)) return false
        val hasAmount = MoneyParser.extract(text) != null
        if (!hasAmount) return false
        val lower = text.lowercase()
        return strongActions.any { lower.contains(it) }
    }

    fun recordSeen(context: Context, packageName: String, accepted: Boolean) {
        if (packageName.isBlank()) return
        synchronized(this) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val list = readSeen(prefs).toMutableList()
            val index = list.indexOfFirst { it.optString("packageName") == packageName }
            val now = System.currentTimeMillis()
            if (index >= 0) {
                val item = list[index]
                item.put("count", item.optInt("count", 0) + 1)
                item.put("lastSeenMillis", now)
                item.put("accepted", accepted)
                item.put("label", SourceRegistry.labelFor(packageName))
                list[index] = item
            } else {
                list += JSONObject().apply {
                    put("packageName", packageName)
                    put("label", SourceRegistry.labelFor(packageName))
                    put("count", 1)
                    put("lastSeenMillis", now)
                    put("accepted", accepted)
                }
            }
            val trimmed = list.sortedByDescending { it.optLong("lastSeenMillis", 0) }.take(60)
            val array = JSONArray()
            trimmed.forEach { array.put(it) }
            prefs.edit().putString(KEY_SEEN, array.toString()).apply()
        }
    }

    fun seen(context: Context): List<SeenSource> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val disabled = stringSet(prefs, KEY_DISABLED)
        val trusted = stringSet(prefs, KEY_TRUSTED)
        return readSeen(prefs).mapNotNull { item ->
            val packageName = item.optString("packageName")
            if (packageName.isBlank()) return@mapNotNull null
            SeenSource(
                packageName = packageName,
                label = item.optString("label").ifBlank { SourceRegistry.labelFor(packageName) },
                count = item.optInt("count", 0),
                lastSeenMillis = item.optLong("lastSeenMillis", 0),
                accepted = item.optBoolean("accepted", false),
                trusted = trusted.contains(packageName),
                known = SourceRegistry.isKnown(packageName) && !disabled.contains(packageName),
            )
        }
    }

    fun clearSeen(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_SEEN)
            .apply()
    }

    private fun readSeen(prefs: android.content.SharedPreferences): List<JSONObject> {
        val raw = prefs.getString(KEY_SEEN, "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        return buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let(::add)
            }
        }
    }

    private fun stringSet(prefs: android.content.SharedPreferences?, key: String): Set<String> {
        val raw = prefs?.getStringSet(key, emptySet()).orEmpty()
        return raw.filter { it.isNotBlank() }.toSet()
    }
}

/**
 * 同一条通知可能被系统重复投递（更新、分组刷新）。
 * 这里按「通知 key + 文本指纹」去重，避免同一笔账记两次。
 */
object NotificationDedupe {
    private const val PREFS_NAME = "jier_notification_dedupe"
    private const val KEY_RECENT = "recent_signatures"
    private const val MAX_RECORDS = 200
    private const val TTL_MS = 12 * 60 * 60 * 1000L

    fun shouldProcess(context: Context, notificationKey: String, signature: String): Boolean {
        val base = notificationKey.ifBlank { signature }
        if (base.isBlank()) return true
        // 同一条通知被系统重投（内容没变）时指纹相同 → 只处理第一次；
        // 内容变了（付款中 → 付款成功）指纹不同 → 当成新事件处理。
        val fingerprint = if (signature.isBlank()) base else "$base|$signature"
        synchronized(this) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val now = System.currentTimeMillis()
            val entries = readEntries(prefs)
                .filter { now - it.second <= TTL_MS }
                .toMutableList()
            val duplicate = entries.any { it.first == fingerprint }
            entries.removeAll { it.first == fingerprint }
            entries += fingerprint to now
            val array = JSONArray()
            entries.takeLast(MAX_RECORDS).forEach { (name, timestamp) ->
                array.put(JSONObject().apply { put("key", name); put("at", timestamp) })
            }
            prefs.edit().putString(KEY_RECENT, array.toString()).apply()
            return !duplicate
        }
    }

    private fun readEntries(prefs: android.content.SharedPreferences): List<Pair<String, Long>> {
        val raw = prefs.getString(KEY_RECENT, "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val key = item.optString("key")
                if (key.isNotBlank()) add(key to item.optLong("at", 0))
            }
        }
    }
}
