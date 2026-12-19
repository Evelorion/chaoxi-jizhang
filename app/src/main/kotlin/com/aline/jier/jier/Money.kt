package com.aline.jier.jier

/**
 * 通知里认出来的「金额 + 币种」。
 *
 * 金额和币种都只来自通知原文：模型不参与、也不许猜。
 * 认不出币种时落到默认货币（人民币），但会带上 [assumed] 标记，
 * 让上游知道"这是我们假设的"，不是通知里写的事实。
 */
data class MoneyAmount(
    val amount: Double,
    val currencyCode: String,
    /** true = 通知里没写币种，按默认货币处理。 */
    val assumed: Boolean,
)

/**
 * 币种识别。
 *
 * 现实里的通知写法很杂：
 * - "消费人民币36.80元"、"￥36.80"、"RMB 36.80"        → CNY
 * - "Charged $12.34"、"12.34 USD"、"US$9.99"         → USD
 * - "HK$88.00"、"88.00 港币"、"HKD 88"                → HKD
 * - "¥1,200"（日本场景下 ¥ 是日元，按上下文判断）       → JPY
 *
 * 判定顺序：
 * 1. 币种标记离金额越近越可信（同一个数字旁边的标记优先）；
 * 2. 标记越长越具体（HK$ 比 $ 可信，人民币 比 元 可信）；
 * 3. 都没有 → 默认人民币，assumed = true。
 */
object MoneyParser {
    const val DEFAULT_CURRENCY = "CNY"

    /** 允许千分位、最多三位小数（部分银行会写三位）。 */
    private const val NUMBER =
        """(?:[0-9]{1,3}(?:,[0-9]{3})+(?:\.[0-9]{1,3})?|[0-9]+(?:\.[0-9]{1,3})?)"""

    private val currencySymbols = mapOf(
        "CNY" to "¥",
        "USD" to "US$",
        "HKD" to "HK$",
        "TWD" to "NT$",
        "MOP" to "MOP$",
        "EUR" to "€",
        "GBP" to "£",
        "JPY" to "¥",
        "KRW" to "₩",
        "SGD" to "S$",
        "AUD" to "A$",
        "CAD" to "C$",
        "NZD" to "NZ$",
        "THB" to "฿",
        "INR" to "₹",
        "RUB" to "₽",
        "CHF" to "CHF ",
        "AED" to "AED ",
        "MYR" to "RM ",
        "PHP" to "₱",
        "VND" to "₫",
        "IDR" to "Rp ",
    )

    private val currencyLabels = mapOf(
        "CNY" to "人民币",
        "USD" to "美元",
        "HKD" to "港币",
        "TWD" to "新台币",
        "MOP" to "澳门元",
        "EUR" to "欧元",
        "GBP" to "英镑",
        "JPY" to "日元",
        "KRW" to "韩元",
        "SGD" to "新加坡元",
        "AUD" to "澳元",
        "CAD" to "加元",
        "NZD" to "新西兰元",
        "THB" to "泰铢",
        "INR" to "印度卢比",
        "RUB" to "卢布",
        "CHF" to "瑞士法郎",
        "AED" to "迪拉姆",
        "MYR" to "林吉特",
        "PHP" to "比索",
        "VND" to "越南盾",
        "IDR" to "印尼盾",
    )

    private data class Marker(val regex: Regex, val code: String)

    /** 写在金额前面的币种标记。长的写前面，短符号写最后。 */
    private val prefixMarkers: List<Marker> = listOf(
        Marker(Regex("""US\$|USD|U\$"""), "USD"),
        Marker(Regex("""HK\$|HKD"""), "HKD"),
        Marker(Regex("""NT\$|TWD"""), "TWD"),
        Marker(Regex("""MOP\$|MOP"""), "MOP"),
        Marker(Regex("""AU\$|A\$|AUD"""), "AUD"),
        Marker(Regex("""CA\$|C\$|CAD"""), "CAD"),
        Marker(Regex("""NZ\$|NZD"""), "NZD"),
        Marker(Regex("""S\$|SGD"""), "SGD"),
        Marker(Regex("""RMB|CNY"""), "CNY"),
        Marker(Regex("""JPY"""), "JPY"),
        Marker(Regex("""EUR"""), "EUR"),
        Marker(Regex("""GBP"""), "GBP"),
        Marker(Regex("""KRW"""), "KRW"),
        Marker(Regex("""€"""), "EUR"),
        Marker(Regex("""£"""), "GBP"),
        Marker(Regex("""₩"""), "KRW"),
        Marker(Regex("""₽"""), "RUB"),
        Marker(Regex("""₹"""), "INR"),
        Marker(Regex("""฿"""), "THB"),
        Marker(Regex("""₫"""), "VND"),
        Marker(Regex("""₱"""), "PHP"),
        // 单个 $ / ¥ 最模糊，放最后；具体归属由上下文和"最长优先"决定。
        Marker(Regex("""\$"""), "USD"),
        Marker(Regex("""¥|￥"""), "CNY"),
    )

    /** 写在金额后面的币种标记："36.80 元"、"12.34 美元"、"88.00 HKD"。 */
    private val suffixMarkers: List<Marker> = listOf(
        Marker(Regex("""人民币|人民幣|RMB|CNY"""), "CNY"),
        Marker(Regex("""美元|美金|美刀|USD"""), "USD"),
        Marker(Regex("""港币|港幣|港元|HKD"""), "HKD"),
        Marker(Regex("""新台币|新台幣|台币|台幣|TWD"""), "TWD"),
        Marker(Regex("""澳门元|澳門元|澳門幣|澳门币|MOP"""), "MOP"),
        Marker(Regex("""日元|日圓|日圆|円|JPY"""), "JPY"),
        Marker(Regex("""欧元|歐元|EUR"""), "EUR"),
        Marker(Regex("""英镑|英鎊|GBP"""), "GBP"),
        Marker(Regex("""韩元|韓元|KRW"""), "KRW"),
        Marker(Regex("""泰铢|泰銖|THB"""), "THB"),
        Marker(Regex("""卢比|盧比|INR"""), "INR"),
        Marker(Regex("""卢布|盧布|RUB"""), "RUB"),
        Marker(Regex("""新加坡元|新元|SGD"""), "SGD"),
        Marker(Regex("""澳元|澳币|澳幣|AUD"""), "AUD"),
        Marker(Regex("""加元|加币|加幣|CAD"""), "CAD"),
        Marker(Regex("""新西兰元|紐西蘭元|NZD"""), "NZD"),
        Marker(Regex("""瑞士法郎|CHF"""), "CHF"),
        Marker(Regex("""迪拉姆|AED"""), "AED"),
        Marker(Regex("""林吉特|令吉|MYR"""), "MYR"),
        Marker(Regex("""比索|PHP"""), "PHP"),
        Marker(Regex("""越南盾|VND"""), "VND"),
        Marker(Regex("""印尼盾|IDR"""), "IDR"),
        // "36.80元" 最常见，但"元"这个字本身太通用，放在最后。
        Marker(Regex("""元|圓|块|塊"""), "CNY"),
    )

    /**
     * 金额候选。明确标记“实付/实际支付/扣款金额/退款金额”的结算金额最高优先（防止多数字通知误抓原价或立减优惠），
     * 其次是带币种标记的写法，再次是"金额：12.34"，最后是紧跟在动作词后面的裸数字。
     */
    private val settledAmountAnchorRegex = Regex(
        """(?:实付(?:金额|款)?|实际支付|实扣|实收|扣款金额|支付金额|消费金额|交易金额|支出金额|入账金额|到账金额|退款金额)\s*[：:为]?\s*(?:人民币|人民幣|RMB|CNY|HK\$|US\$|NT\$|MOP\$|[¥￥$€£])?\s*(?<amount>$NUMBER)""",
        RegexOption.IGNORE_CASE,
    )

    private val amountRegexes: List<Regex> = buildList {
        add(settledAmountAnchorRegex)
        // 注意：标记本身是 A|B|C 这种写法，必须用 (?:…) 包起来，
        // 否则拼接后 `\s*金额` 只会跟到最后一个分支上（US$|USD 就只有 USD 能带金额）。
        prefixMarkers.forEach { marker ->
            add(Regex("""(?:${marker.regex.pattern})\s*(?<amount>$NUMBER)"""))
        }
        suffixMarkers.forEach { marker ->
            add(Regex("""(?<amount>$NUMBER)\s*(?:${marker.regex.pattern})"""))
        }
        add(Regex("""(?:金额|金額|amount|Amount)[：:\s]*(?<amount>$NUMBER)"""))
        add(
            Regex(
                """(?:转账|轉帳|转賬|轉賬|收款|付款|支付|收钱|收錢|到账|到帳|退款|消费|消費|扣款|支出|收入|入账|入帳|交易|paid|received|debited|credited|charged|refund|payment|spent)[^\d¥￥\$]{0,20}(?:金额|金額|amount)?[：:\s]*(?<amount>$NUMBER)""",
                RegexOption.IGNORE_CASE,
            ),
        )
    }

    fun symbolFor(code: String): String =
        currencySymbols[code.uppercase()] ?: "${code.uppercase()} "

    fun labelFor(code: String): String =
        currencyLabels[code.uppercase()] ?: code.uppercase()

    fun isKnown(code: String): Boolean = currencyLabels.containsKey(code.uppercase())

    /** 金额 + 币种一起认；认不出金额返回 null。 */
    fun extract(text: String): MoneyAmount? {
        if (text.isBlank()) return null
        val normalized = text.replace('\u00A0', ' ')
        for (regex in amountRegexes) {
            val match = regex.find(normalized) ?: continue
            val raw = match.groups["amount"]?.value ?: continue
            val amount = raw.replace(",", "").toDoubleOrNull() ?: continue
            if (amount <= 0.0) continue
            val amountRange = match.groups["amount"]?.range
            val anchor = amountRange?.let { (it.first + it.last) / 2 } ?: match.range.last
            val currency = bestMarker(normalized, anchor)
            return MoneyAmount(
                amount = amount,
                currencyCode = currency ?: DEFAULT_CURRENCY,
                assumed = currency == null,
            )
        }
        return null
    }

    /** 只要金额，老代码兼容用。 */
    fun extractAmount(text: String): Double? = extract(text)?.amount

    /** 整条通知里最可信的币种；认不出来返回 null。 */
    fun currencyFromWholeText(text: String): String? = bestMarker(text, -1)

    /** ¥ / $ 这类符号要结合上下文判断，避免把美元认成人民币。 */
    private fun resolveAmbiguous(code: String, text: String): String {
        if (code == "CNY" && (
                text.contains("日元") || text.contains("日圓") ||
                    text.contains("円") || text.contains("JPY")
                )
        ) {
            return "JPY"
        }
        if (code == "USD") {
            return when {
                text.contains("港币") || text.contains("港幣") || text.contains("港元") -> "HKD"
                text.contains("新台币") || text.contains("新台幣") || text.contains("台币") -> "TWD"
                text.contains("澳门元") || text.contains("澳門元") -> "MOP"
                text.contains("澳元") || text.contains("澳币") || text.contains("澳幣") -> "AUD"
                text.contains("加元") || text.contains("加币") || text.contains("加幣") -> "CAD"
                text.contains("新加坡元") || text.contains("新元") -> "SGD"
                text.contains("新西兰") || text.contains("紐西蘭") -> "NZD"
                text.contains("欧元") || text.contains("歐元") -> "EUR"
                text.contains("英镑") || text.contains("英鎊") -> "GBP"
                else -> "USD"
            }
        }
        return code
    }

    private data class MarkerHit(val code: String, val score: Int)

    /**
     * 挑最可信的币种标记。
     *
     * 打分 = 标记长度 × 100 − 离金额的距离（[anchor] 为金额中心；-1 表示不按距离算）。
     * 于是 "HK$88" 认 HKD 而不是 USD；"Charged $12.34 元気寿司" 认 USD 而不是被店名里的"元"带偏；
     * 两个一样可信的标记同时出现时不猜，返回 null（交给默认货币并标 assumed）。
     */
    fun bestMarker(text: String, anchor: Int): String? {
        if (text.isBlank()) return null
        val hits = mutableListOf<MarkerHit>()
        fun collect(marker: Marker) {
            marker.regex.findAll(text).forEach { hit ->
                val distance = if (anchor < 0) 0 else {
                    val center = (hit.range.first + hit.range.last) / 2
                    kotlin.math.abs(center - anchor).coerceAtMost(99)
                }
                hits += MarkerHit(resolveAmbiguous(marker.code, text), hit.value.length * 100 - distance)
            }
        }
        prefixMarkers.forEach(::collect)
        suffixMarkers.forEach(::collect)
        if (hits.isEmpty()) return null
        val best = hits.maxOf { it.score }
        val winners = hits.filter { it.score == best }.map { it.code }.toSet()
        return if (winners.size == 1) winners.first() else null
    }
}
