package com.aline.jier.jier.model

import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

data class CurrencyInfo(
    val code: String,
    val symbol: String,
    val label: String,
    val decimalDigits: Int,
) {
    val isPrimary: Boolean get() = code == "CNY"

    fun format(amount: Double, signed: Boolean = false, masked: Boolean = false): String {
        if (masked) return if (signed) "${symbol}••••" else "••••"
        val nf = NumberFormat.getNumberInstance(Locale.CHINA).apply {
            minimumFractionDigits = decimalDigits
            maximumFractionDigits = decimalDigits
            isGroupingUsed = true
        }
        val body = nf.format(abs(amount))
        val text = "$symbol$body"
        if (!signed) return if (amount < 0) "-$text" else text
        return when {
            amount > 0 -> "+$text"
            amount < 0 -> "-$text"
            else -> text
        }
    }
}

object Currencies {
    val cny = CurrencyInfo("CNY", "¥", "人民币", 2)
    val usd = CurrencyInfo("USD", "US$", "美元", 2)
    val hkd = CurrencyInfo("HKD", "HK$", "港币", 2)
    val twd = CurrencyInfo("TWD", "NT$", "新台币", 2)
    val mop = CurrencyInfo("MOP", "MOP$", "澳门元", 2)
    val eur = CurrencyInfo("EUR", "€", "欧元", 2)
    val gbp = CurrencyInfo("GBP", "£", "英镑", 2)
    val jpy = CurrencyInfo("JPY", "¥", "日元", 0)
    val krw = CurrencyInfo("KRW", "₩", "韩元", 0)
    val sgd = CurrencyInfo("SGD", "S$", "新加坡元", 2)
    val aud = CurrencyInfo("AUD", "A$", "澳元", 2)
    val cad = CurrencyInfo("CAD", "C$", "加元", 2)
    val nzd = CurrencyInfo("NZD", "NZ$", "新西兰元", 2)
    val thb = CurrencyInfo("THB", "฿", "泰铢", 2)
    val inr = CurrencyInfo("INR", "₹", "印度卢比", 2)
    val rub = CurrencyInfo("RUB", "₽", "卢布", 2)
    val chf = CurrencyInfo("CHF", "CHF ", "瑞士法郎", 2)
    val aed = CurrencyInfo("AED", "AED ", "迪拉姆", 2)
    val myr = CurrencyInfo("MYR", "RM ", "林吉特", 2)
    val php = CurrencyInfo("PHP", "₱", "比索", 2)
    val vnd = CurrencyInfo("VND", "₫", "越南盾", 0)
    val idr = CurrencyInfo("IDR", "Rp ", "印尼盾", 0)

    val catalog: List<CurrencyInfo> = listOf(
        cny, usd, hkd, twd, mop, eur, gbp, jpy, krw, sgd, aud,
        cad, nzd, thb, inr, rub, chf, aed, myr, php, vnd, idr
    )

    fun of(code: String?): CurrencyInfo {
        val normalized = code.orEmpty().trim().uppercase()
        if (normalized.isEmpty()) return cny
        return catalog.firstOrNull { it.code == normalized }
            ?: CurrencyInfo(normalized, "$normalized ", normalized, 2)
    }

    fun rateToCny(settings: VaultSettings, currencyCode: String): Double? {
        val code = currencyCode.trim().uppercase()
        if (code.isEmpty() || code == "CNY") return 1.0
        val manual = settings.currencyRates[code]?.takeIf { it > 0.0 }
        if (manual != null) return manual
        val auto = settings.autoCurrencyRates[code]?.takeIf { it > 0.0 }
        return auto
    }

    fun isManualRate(settings: VaultSettings, currencyCode: String): Boolean {
        val code = currencyCode.trim().uppercase()
        return (settings.currencyRates[code] ?: 0.0) > 0.0
    }

    fun entryAmountInCny(
        entry: LedgerEntry,
        settings: VaultSettings,
        useNetAmount: Boolean = true,
    ): Double? {
        val rate = rateToCny(settings, entry.currency) ?: return null
        val effective = if (useNetAmount) {
            when (entry.type) {
                EntryType.expense -> entry.netAmount
                EntryType.income -> if (entry.isLinkedRefund) 0.0 else entry.amount
                EntryType.transfer -> entry.amount
            }
        } else {
            entry.amount
        }
        return effective * rate
    }

    fun sumByCurrency(
        entries: Iterable<LedgerEntry>,
        type: EntryType? = null,
        useNetAmount: Boolean = true,
    ): Map<String, Double> {
        val sums = linkedMapOf<String, Double>()
        for (entry in entries) {
            if (entry.type == EntryType.transfer) continue
            if (type != null && entry.type != type) continue
            val effective = if (useNetAmount) {
                when (entry.type) {
                    EntryType.expense -> entry.netAmount
                    EntryType.income -> if (entry.isLinkedRefund) 0.0 else entry.amount
                    EntryType.transfer -> 0.0
                }
            } else {
                entry.amount
            }
            if (useNetAmount && effective <= 0.0) continue
            val code = of(entry.currency).code
            sums[code] = (sums[code] ?: 0.0) + effective
        }
        return sums
    }

    fun unconvertedCurrencies(
        entries: Iterable<LedgerEntry>,
        settings: VaultSettings,
    ): List<CurrencyInfo> {
        val missing = linkedSetOf<CurrencyInfo>()
        for (entry in entries) {
            if (entry.type == EntryType.transfer) continue
            if (rateToCny(settings, entry.currency) == null) {
                missing += of(entry.currency)
            }
        }
        return missing.toList()
    }

    fun foreignCurrencyNote(
        entries: Iterable<LedgerEntry>,
        settings: VaultSettings,
        type: EntryType? = null,
        masked: Boolean = false,
    ): String {
        val foreignEntries = entries.filter {
            it.type != EntryType.transfer &&
                (type == null || it.type == type) &&
                !of(it.currency).isPrimary
        }
        if (foreignEntries.isEmpty()) return ""
        val byCode = sumByCurrency(foreignEntries, type = type)
        val unrated = unconvertedCurrencies(foreignEntries, settings).map { it.code }.toSet()
        val parts = byCode.entries.map { (code, sum) ->
            val info = of(code)
            val suffix = if (code in unrated) "（未折算）" else ""
            "${info.format(sum, masked = masked)}$suffix"
        }
        return "另有 ${foreignEntries.size} 笔外币：${parts.joinToString("、")}"
    }
}
