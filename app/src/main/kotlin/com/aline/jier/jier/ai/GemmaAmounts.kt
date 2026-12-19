package com.aline.jier.jier.ai

private val number = Regex("""(?<![\d.])(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?(?![\d.])""")

internal fun supportedAmount(amount: Double, source: String): Boolean {
    if (!amount.isFinite() || amount <= 0) return false
    return number.findAll(source).any {
        it.value.replace(",", "").toDoubleOrNull() == amount
    }
}

private val unsafeExpense = Regex(
    """退款|退回|退货|撤销|冲正|收款|到账|入账|转入|转账|还款|待支付|未支付|支付失败|扣款失败|预授权|优惠券|领券|最高可|额度|美元|港币|日元|欧元|英镑|外币|USD|HKD|JPY|EUR|GBP|[$€£]""",
    RegexOption.IGNORE_CASE,
)
private val paidAmount = Regex(
    """(?:实付(?:金额)?|实际支付|已支付|支付成功|付款成功|消费金额|扣款成功|成功扣款|已扣款|支出金额)\s*[:：为]?\s*(?:人民币|CNY|[¥￥])?\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)(?![\d.])(?=元|人民币|CNY|[，,。；;！!\s]|$)""",
    RegexOption.IGNORE_CASE,
)

// Only the legacy strict single-CNY-paid-amount check (kept for GemmaLedgerTest invariants).
internal fun confirmedExpense(amount: Double, source: String): Boolean {
    if (!supportedAmount(amount, source) || unsafeExpense.containsMatchIn(source)) return false
    val paid = paidAmount.findAll(source).map { it.groupValues[1].replace(",", "").toDouble() }.toList()
    return paid.singleOrNull() == amount
}

private val unexecutedOrPromoStateRegex = Regex(
    """待支付|未支付|支付失败|扣款失败|交易关闭|订单取消|已撤销|预授权撤销|最高可[领减返省赚]|赢取高达|可借额度|授信额度""",
    RegexOption.IGNORE_CASE,
)

private val nonTransactionNumberRegex = Regex(
    """(?:尾号|尾號|ending|尾數|余额|餘額|可用额度|原价|总额|立减|立減|满减|优惠|優惠|抵扣|减免|返现|积分)\s*[：:为]?\s*(?:人民币|人民幣|CNY|RMB|HK\$|US\$|[¥￥$€£])?\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)(?![\d.])""",
    RegexOption.IGNORE_CASE,
)

private val settledTransactionNumberRegex = Regex(
    """(?:实付(?:金额|款)?|实际支付|实扣|实收|支付成功|付款成功|已支付|扣款(?:金额|成功)?|消费(?:金额|人民币)?|支出(?:金额|人民币)?|入账(?:金额)?|到账(?:金额)?|退款(?:金额|成功|到账)?|转账|收款)\s*[：:为]?\s*(?:人民币|人民幣|CNY|RMB|HK\$|US\$|[¥￥$€£])?\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)(?![\d.])""",
    RegexOption.IGNORE_CASE,
)

/**
 * 全场景 AI 大脑通知金额防幻觉校验（支持支出 / 收入 / 退款 / 转账 及多币种）：
 * 1. 模型提取的金额必须原原本本出现在通知文本中（`supportedAmount == true`，零编造）；
 * 2. 拦截未支付/失败/授信广告状态；
 * 3. 拦截把卡尾号（如 `尾号1234`）、账户余额（`余额900`）、原价（`原价30`）或优惠抵扣额（`立减5`）误当成实付金额的情况。
 */
internal fun validateBrainRescuedAmount(amount: Double, source: String): Boolean {
    if (!supportedAmount(amount, source)) return false
    if (unexecutedOrPromoStateRegex.containsMatchIn(source)) return false

    val settledHits = settledTransactionNumberRegex.findAll(source)
        .mapNotNull { it.groupValues[1].replace(",", "").toDoubleOrNull() }
        .toList()
    if (settledHits.any { kotlin.math.abs(it - amount) < 0.005 }) {
        return true
    }

    val excludedNumbers = nonTransactionNumberRegex.findAll(source)
        .mapNotNull { it.groupValues[1].replace(",", "").toDoubleOrNull() }
        .toList()
    val allOccurrences = number.findAll(source)
        .mapNotNull { it.value.replace(",", "").toDoubleOrNull() }
        .count { kotlin.math.abs(it - amount) < 0.005 }
    val excludedOccurrences = excludedNumbers.count { kotlin.math.abs(it - amount) < 0.005 }

    // Reject if every occurrence of `amount` in `source` belongs to a tail number / balance / discount / original price
    return allOccurrences > excludedOccurrences
}

private val statistic = Regex("""[+\-−]?\d[\d,]*(?:\.\d+)?%?""")
internal fun preservesStats(facts: String, reply: String): Boolean {
    fun values(text: String) = statistic.findAll(text).map { it.value }.toList()
    return reply.isNotBlank() && values(facts) == values(reply)
}

private val currencyMentionRegex = Regex(
    """(?:[¥￥$€£]|HK\$|US\$|CNY|RMB|HKD|USD)\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)|((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)\s*(?:元|块|港币|港元|美元|人民币)""",
    RegexOption.IGNORE_CASE,
)

/**
 * 校验开放式问答回复中提到的所有金额数字是否均有真实账本依据（零幻觉守卫）：
 * - 回复中出现的每一笔金额必须能在 groundingContext 中直接找到（±0.05 舍入容差），
 *   或等于其中任意两项金额的和/差（如模型帮忙算了剩余/合计）；若模型凭空编造未出现的金额则拒绝。
 */
internal fun isGroundedNumericReply(groundingContext: String, reply: String): Boolean {
    if (reply.isBlank()) return false
    val replyAmounts = currencyMentionRegex.findAll(reply).mapNotNull { m ->
        val raw = m.groupValues[1].ifEmpty { m.groupValues[2] }
        raw.replace(",", "").toDoubleOrNull()
    }.toList()
    if (replyAmounts.isEmpty()) return true

    val groundedNumbers = number.findAll(groundingContext).mapNotNull {
        it.value.replace(",", "").toDoubleOrNull()
    }.distinct().toList()
    if (groundedNumbers.isEmpty()) return false

    return replyAmounts.all { target ->
        if (kotlin.math.abs(target) < 0.01) return@all true
        val directHit = groundedNumbers.any { g -> kotlin.math.abs(g - target) <= 0.05 }
        if (directHit) return@all true
        // Allow simple 2-term sum or difference (e.g., total or remaining budget)
        var derivedHit = false
        outer@ for (i in groundedNumbers.indices) {
            for (j in i until groundedNumbers.size) {
                val a = groundedNumbers[i]
                val b = groundedNumbers[j]
                if (kotlin.math.abs((a + b) - target) <= 0.06 ||
                    kotlin.math.abs(kotlin.math.abs(a - b) - target) <= 0.06
                ) {
                    derivedHit = true
                    break@outer
                }
            }
        }
        derivedHit
    }
}
