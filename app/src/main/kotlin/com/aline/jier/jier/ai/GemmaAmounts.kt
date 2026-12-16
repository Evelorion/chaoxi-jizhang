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

// Only the ambiguous notification rescue path constructs CNY expenses directly.
internal fun confirmedExpense(amount: Double, source: String): Boolean {
    if (!supportedAmount(amount, source) || unsafeExpense.containsMatchIn(source)) return false
    val paid = paidAmount.findAll(source).map { it.groupValues[1].replace(",", "").toDouble() }.toList()
    return paid.singleOrNull() == amount
}

private val statistic = Regex("""[+\-−]?\d[\d,]*(?:\.\d+)?%?""")
internal fun preservesStats(facts: String, reply: String): Boolean {
    fun values(text: String) = statistic.findAll(text).map { it.value }.toList()
    return reply.isNotBlank() && values(facts) == values(reply)
}
