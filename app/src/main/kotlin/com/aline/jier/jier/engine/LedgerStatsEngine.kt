package com.aline.jier.jier.engine

import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.AppCategory
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.ExpenseMood
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.LedgerPeriod
import com.aline.jier.jier.model.LifePillar
import com.aline.jier.jier.model.PaymentChannel
import com.aline.jier.jier.model.RecurringPlan
import com.aline.jier.jier.model.VaultSettings
import com.aline.jier.jier.model.parseIsoLocal
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

data class StatsBucket(
    var expenseCny: Double = 0.0,
    var incomeCny: Double = 0.0,
    var count: Int = 0,
    val byCategoryCny: MutableMap<String, Double> = mutableMapOf(),
)

class LedgerStatsIndex(
    val days: Map<LocalDate, StatsBucket>,
    val months: Map<YearMonth, StatsBucket>,
    val versionKey: String,
) {
    fun range(start: LocalDate, end: LocalDate): StatsBucket {
        val result = StatsBucket()
        var cursor = start
        while (!cursor.isAfter(end)) {
            days[cursor]?.let { b ->
                result.expenseCny += b.expenseCny
                result.incomeCny += b.incomeCny
                result.count += b.count
                b.byCategoryCny.forEach { (cat, v) ->
                    result.byCategoryCny[cat] = (result.byCategoryCny[cat] ?: 0.0) + v
                }
            }
            cursor = cursor.plusDays(1)
        }
        return result
    }
}

data class BurnRatePrediction(
    val spentSoFar: Double,
    val dailyAverage: Double,
    val projectedMonthTotal: Double,
    val budgetTarget: Double,
    val safePerDayRemaining: Double,
    val daysLeft: Int,
    val overBudget: Boolean,
)

data class SubscriptionRadarItem(
    val merchant: String,
    val amount: Double,
    val currency: String,
    val expectedDate: LocalDate,
    val daysUntil: Int,
    val categoryId: String,
)

enum class AnomalyKind(val label: String) {
    duplicate("疑似重复扣款"),
    priceJump("消费突增"),
    bigAmount("大额支出"),
}

data class LedgerAnomaly(
    val entry: LedgerEntry,
    val kind: AnomalyKind,
    val summary: String,
)

data class MoodSummary(
    val mood: ExpenseMood,
    val totalCny: Double,
    val count: Int,
    val averageCny: Double,
)

data class SankeyFlowItem(
    val channel: PaymentChannel,
    val category: AppCategory,
    val totalCny: Double,
)

data class BudgetOverallHero(
    val budgetId: String,
    val name: String,
    val spent: Double,
    val limit: Double,
    val daysLeft: Int,
    val dailySafe: Double,
    val paceDelta: Double?,
)

object LedgerStatsEngine {

    fun buildIndex(book: LedgerBook): LedgerStatsIndex {
        val days = HashMap<LocalDate, StatsBucket>()
        val months = HashMap<YearMonth, StatsBucket>()
        for (entry in book.entries) {
            if (entry.type == EntryType.transfer) continue
            val cny = Currencies.entryAmountInCny(entry, book.settings) ?: continue
            val dt = entry.occurredLocalDateTime()
            val day = dt.toLocalDate()
            val ym = YearMonth.from(day)
            val dBucket = days.getOrPut(day) { StatsBucket() }
            val mBucket = months.getOrPut(ym) { StatsBucket() }
            if (entry.type == EntryType.expense) {
                dBucket.expenseCny += cny
                mBucket.expenseCny += cny
                dBucket.byCategoryCny[entry.categoryId] = (dBucket.byCategoryCny[entry.categoryId] ?: 0.0) + cny
                mBucket.byCategoryCny[entry.categoryId] = (mBucket.byCategoryCny[entry.categoryId] ?: 0.0) + cny
            } else if (entry.type == EntryType.income) {
                dBucket.incomeCny += cny
                mBucket.incomeCny += cny
            }
            dBucket.count += 1
            mBucket.count += 1
        }
        return LedgerStatsIndex(days, months, "${book.entries.size}|${book.updatedAt}")
    }

    fun overallHeroBudget(book: LedgerBook, today: LocalDate = LocalDate.now()): BudgetOverallHero? {
        val overall = book.budgets.firstOrNull { it.isOverall && it.limitAmount > 0 }
            ?: run {
                val sumLimits = book.budgets.filter { it.limitAmount > 0 }.sumOf { it.limitAmount }
                if (sumLimits <= 0) return null
                null
            }
        val ym = YearMonth.from(today)
        val monthStart = ym.atDay(1)
        val monthEnd = ym.atEndOfMonth()
        val daysLeft = (ChronoUnit.DAYS.between(today, monthEnd).toInt() + 1).coerceAtLeast(1)
        val elapsed = (ChronoUnit.DAYS.between(monthStart, today).toInt() + 1).coerceAtLeast(1)
        val totalDays = ym.lengthOfMonth()

        val monthSpent = book.entries.filter {
            it.type == EntryType.expense &&
                YearMonth.from(it.occurredLocalDateTime().toLocalDate()) == ym
        }.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }

        val limit = overall?.limitAmount ?: book.budgets.sumOf { it.limitAmount }
        val remaining = limit - monthSpent
        val dailySafe = remaining / daysLeft
        val paceDelta = if (elapsed >= 3 && elapsed < totalDays) {
            limit - (monthSpent / elapsed * totalDays)
        } else null

        return BudgetOverallHero(
            budgetId = overall?.id ?: "overall",
            name = overall?.name?.ifBlank { "${ym.monthValue}月总预算" } ?: "${ym.monthValue}月总预算",
            spent = monthSpent,
            limit = limit,
            daysLeft = daysLeft,
            dailySafe = dailySafe,
            paceDelta = paceDelta,
        )
    }

    fun predictBurnRate(book: LedgerBook, today: LocalDate = LocalDate.now()): BurnRatePrediction {
        val ym = YearMonth.from(today)
        val spent = book.entries.filter {
            it.type == EntryType.expense &&
                YearMonth.from(it.occurredLocalDateTime().toLocalDate()) == ym
        }.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
        val dayOfMonth = today.dayOfMonth.coerceAtLeast(1)
        val totalDays = ym.lengthOfMonth()
        val daysLeft = (totalDays - dayOfMonth + 1).coerceAtLeast(1)
        val dailyAvg = spent / dayOfMonth
        val projected = dailyAvg * totalDays
        val overallBudget = book.budgets.firstOrNull { it.isOverall && it.limitAmount > 0 }?.limitAmount
            ?: book.budgets.sumOf { it.limitAmount }.takeIf { it > 0 }
            ?: 4000.0
        val safeRemaining = (overallBudget - spent) / daysLeft
        return BurnRatePrediction(
            spentSoFar = spent,
            dailyAverage = dailyAvg,
            projectedMonthTotal = projected,
            budgetTarget = overallBudget,
            safePerDayRemaining = safeRemaining,
            daysLeft = daysLeft,
            overBudget = projected > overallBudget,
        )
    }

    fun subscriptionMonthlyLoad(plans: List<RecurringPlan>, settings: VaultSettings): Double {
        return plans.filter { it.active }.sumOf { plan ->
            val rate = Currencies.rateToCny(settings, plan.currency) ?: 1.0
            (plan.amount * rate) / plan.cycleMonths.coerceAtLeast(1)
        }
    }

    fun subscriptionRadar(book: LedgerBook, today: LocalDate = LocalDate.now()): List<SubscriptionRadarItem> {
        val results = mutableListOf<SubscriptionRadarItem>()
        // 1. User-configured subscriptions due within 1..5 days
        for (plan in book.subscriptions.filter { it.active }) {
            val ym = YearMonth.from(today)
            val safeDay = plan.billingDay.coerceIn(1, ym.lengthOfMonth())
            var due = ym.atDay(safeDay)
            if (due.isBefore(today)) {
                val nextYm = ym.plusMonths(1)
                due = nextYm.atDay(plan.billingDay.coerceIn(1, nextYm.lengthOfMonth()))
            }
            val diff = ChronoUnit.DAYS.between(today, due).toInt()
            if (diff in 0..5) {
                results += SubscriptionRadarItem(
                    merchant = plan.name,
                    amount = plan.amount,
                    currency = plan.currency,
                    expectedDate = due,
                    daysUntil = diff,
                    categoryId = plan.categoryId,
                )
            }
        }
        // 2. Detected recurring merchant+amount within last 120 days
        val cutoff = today.minusDays(120)
        val recent = book.entries.filter {
            it.type == EntryType.expense &&
                it.merchant.isNotBlank() &&
                !it.occurredLocalDateTime().toLocalDate().isBefore(cutoff)
        }
        val grouped = recent.groupBy { "${MerchantCanonicalizer.groupKey(it)}|${"%.2f".format(it.amount)}|${it.currency}" }
        for ((_, list) in grouped) {
            if (list.size < 2) continue
            val sorted = list.sortedByDescending { it.occurredAt }
            val latest = sorted.first()
            val canonicalMerchant = MerchantCanonicalizer.groupKey(latest)
            val prev = sorted[1]
            val gapDays = ChronoUnit.DAYS.between(
                prev.occurredLocalDateTime().toLocalDate(),
                latest.occurredLocalDateTime().toLocalDate()
            )
            if (gapDays in 25..35) {
                val nextDue = latest.occurredLocalDateTime().toLocalDate().plusMonths(1)
                val diff = ChronoUnit.DAYS.between(today, nextDue).toInt()
                if (diff in 0..5 && results.none { MerchantCanonicalizer.canonicalize(it.merchant).ifBlank { it.merchant } == canonicalMerchant }) {
                    results += SubscriptionRadarItem(
                        merchant = canonicalMerchant,
                        amount = latest.amount,
                        currency = latest.currency,
                        expectedDate = nextDue,
                        daysUntil = diff,
                        categoryId = latest.categoryId,
                    )
                }
            }
        }
        return results.sortedBy { it.daysUntil }
    }

    fun detectAnomalies(book: LedgerBook, today: LocalDate = LocalDate.now()): List<LedgerAnomaly> {
        val cutoff = today.minusDays(60)
        val expenses = book.entries.filter {
            it.type == EntryType.expense &&
                !it.isFullyRefunded &&
                !it.occurredLocalDateTime().toLocalDate().isBefore(cutoff)
        }.sortedByDescending { it.occurredAt }
        if (expenses.isEmpty()) return emptyList()

        val anomalies = mutableListOf<LedgerAnomaly>()
        val seenIds = mutableSetOf<String>()

        // 1. Duplicate charges: same canonical merchant & net amount within 10 minutes
        for (i in 0 until expenses.size - 1) {
            val a = expenses[i]
            val b = expenses[i + 1]
            val merchantA = MerchantCanonicalizer.groupKey(a)
            val merchantB = MerchantCanonicalizer.groupKey(b)
            if (merchantA.isNotBlank() && merchantA == merchantB &&
                a.currency == b.currency && abs(a.netAmount - b.netAmount) < 0.01
            ) {
                val mins = abs(ChronoUnit.MINUTES.between(a.occurredLocalDateTime(), b.occurredLocalDateTime()))
                if (mins <= 10 && a.id !in seenIds) {
                    seenIds += a.id
                    anomalies += LedgerAnomaly(
                        entry = a,
                        kind = AnomalyKind.duplicate,
                        summary = "$merchantA 在 $mins 分钟内连续扣款 ${Currencies.of(a.currency).format(a.netAmount)}",
                    )
                }
            }
        }

        // 2. Price jump per canonical merchant
        val byMerchant = expenses.filter { it.merchant.isNotBlank() }.groupBy { MerchantCanonicalizer.groupKey(it) }
        for ((merchant, list) in byMerchant) {
            if (list.size < 4) continue
            val latest = list.first()
            if (latest.id in seenIds) continue
            val daysAgo = ChronoUnit.DAYS.between(latest.occurredLocalDateTime().toLocalDate(), today)
            if (daysAgo > 14) continue
            val sortedAmounts = list.drop(1).mapNotNull { Currencies.entryAmountInCny(it, book.settings) }.sorted()
            val latestCny = Currencies.entryAmountInCny(latest, book.settings) ?: continue
            if (sortedAmounts.isEmpty()) continue
            val median = sortedAmounts[sortedAmounts.size / 2]
            if (median > 0 && latestCny > median * 1.8) {
                seenIds += latest.id
                anomalies += LedgerAnomaly(
                    entry = latest,
                    kind = AnomalyKind.priceJump,
                    summary = "$merchant 本次 ${Currencies.of(latest.currency).format(latest.netAmount)}，高于常消费中位数 ${Currencies.cny.format(median)}",
                )
            }
        }

        // 3. Unusual big amount
        val allAmounts = expenses.mapNotNull { Currencies.entryAmountInCny(it, book.settings) }.sorted()
        if (allAmounts.isNotEmpty()) {
            val overallMedian = allAmounts[allAmounts.size / 2]
            for (e in expenses) {
                if (e.id in seenIds) continue
                val daysAgo = ChronoUnit.DAYS.between(e.occurredLocalDateTime().toLocalDate(), today)
                if (daysAgo > 7) continue
                val cny = Currencies.entryAmountInCny(e, book.settings) ?: continue
                if (cny >= 200.0 && cny > overallMedian * 3.0) {
                    seenIds += e.id
                    anomalies += LedgerAnomaly(
                        entry = e,
                        kind = AnomalyKind.bigAmount,
                        summary = "${e.title.ifBlank { e.merchant }} ${Currencies.of(e.currency).format(e.netAmount)} 远高于近期单笔中位数",
                    )
                }
            }
        }
        return anomalies.take(5)
    }

    fun moodBreakdown(entries: Iterable<LedgerEntry>, settings: VaultSettings): List<MoodSummary> {
        val grouped = entries.filter { it.type == EntryType.expense && it.mood != ExpenseMood.none }
            .groupBy { it.mood }
        return grouped.map { (mood, list) ->
            val sum = list.sumOf { Currencies.entryAmountInCny(it, settings) ?: 0.0 }
            MoodSummary(
                mood = mood,
                totalCny = sum,
                count = list.size,
                averageCny = if (list.isNotEmpty()) sum / list.size else 0.0,
            )
        }.sortedByDescending { it.totalCny }
    }

    fun sankeyFlows(entries: Iterable<LedgerEntry>, settings: VaultSettings): List<SankeyFlowItem> {
        val grouped = entries.filter { it.type == EntryType.expense }
            .groupBy { it.channel to it.categoryId }
        return grouped.mapNotNull { (key, list) ->
            val sum = list.sumOf { Currencies.entryAmountInCny(it, settings) ?: 0.0 }
            if (sum <= 0) null else SankeyFlowItem(
                channel = key.first,
                category = AppCategories.byId(key.second),
                totalCny = sum,
            )
        }.sortedByDescending { it.totalCny }.take(8)
    }

    fun lifePillarTotals(entries: Iterable<LedgerEntry>, settings: VaultSettings): Map<LifePillar, Double> {
        val map = linkedMapOf<LifePillar, Double>()
        for (e in entries) {
            if (e.type != EntryType.expense) continue
            val cny = Currencies.entryAmountInCny(e, settings) ?: continue
            val pillar = AppCategories.byId(e.categoryId).pillar
            map[pillar] = (map[pillar] ?: 0.0) + cny
        }
        return map
    }

    fun matchesTransactionQuery(entry: LedgerEntry, query: String, periods: List<LedgerPeriod>): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        val cat = AppCategories.byId(entry.categoryId).name.lowercase()
        val dt = entry.occurredLocalDateTime()
        val periodName = periods.firstOrNull {
            !dt.isBefore(parseIsoLocal(it.startAt)) && !dt.isAfter(parseIsoLocal(it.endAt))
        }?.name.orEmpty().lowercase()
        return entry.title.lowercase().contains(q) ||
            entry.merchant.lowercase().contains(q) ||
            MerchantCanonicalizer.matchesMerchantFilter(entry, query) ||
            entry.counterpartyName.lowercase().contains(q) ||
            entry.note.lowercase().contains(q) ||
            entry.fundingAccount.lowercase().contains(q) ||
            entry.sourceLabel.lowercase().contains(q) ||
            entry.locationInfo.lowercase().contains(q) ||
            cat.contains(q) ||
            periodName.contains(q) ||
            entry.tags.any { it.lowercase().contains(q) } ||
            "%.2f".format(entry.amount).contains(q)
    }

    fun periodsOverlap(a: LedgerPeriod, b: LedgerPeriod): Boolean {
        val aStart = parseIsoLocal(a.startAt)
        val aEnd = parseIsoLocal(a.endAt)
        val bStart = parseIsoLocal(b.startAt)
        val bEnd = parseIsoLocal(b.endAt)
        return !aEnd.isBefore(bStart) && !bEnd.isBefore(aStart)
    }
}
