package com.aline.jier.jier

import com.aline.jier.jier.ai.LedgerQueryEngine
import com.aline.jier.jier.ai.LocalAiEngine
import com.aline.jier.jier.engine.ClassificationEngine
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.model.AssetAccount
import com.aline.jier.jier.model.BudgetEnvelope
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.PaymentChannel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class RefundNetAmountTest {

    @Test
    fun `partial and multi-batch refunds compute refundedAmount and netAmount accurately`() {
        val t0 = LocalDate.now().atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant()
        val order = LedgerEntry(
            id = "exp-taobao-1",
            title = "淘宝 · 蓝牙耳机套装",
            merchant = "数码旗舰店",
            amount = 200.0,
            type = EntryType.expense,
            categoryId = "digital",
            channel = PaymentChannel.alipay,
            sourceLabel = "淘宝",
            occurredAt = t0.toString(),
            autoPostedAtMillis = t0.toEpochMilli(),
        )
        val partialRefund1 = LedgerEntry(
            id = "ref-1",
            title = "淘宝退款到账",
            merchant = "数码旗舰店",
            amount = 50.0,
            type = EntryType.income,
            categoryId = "other",
            channel = PaymentChannel.alipay,
            sourceLabel = "支付宝",
            occurredAt = t0.plusSeconds(3600).toString(),
            autoPostedAtMillis = t0.plusSeconds(3600).toEpochMilli(),
        )
        val partialRefund2 = LedgerEntry(
            id = "ref-2",
            title = "退货退款",
            merchant = "数码旗舰店",
            amount = 30.0,
            type = EntryType.income,
            categoryId = "other",
            channel = PaymentChannel.alipay,
            sourceLabel = "淘宝",
            occurredAt = t0.plusSeconds(7200).toString(),
            autoPostedAtMillis = t0.plusSeconds(7200).toEpochMilli(),
        )
        // Unrelated refund from different merchant without matching platform must NOT bind partially
        val unrelatedPartial = LedgerEntry(
            id = "ref-unrelated",
            title = "退款成功",
            merchant = "携程酒店",
            amount = 40.0,
            type = EntryType.income,
            categoryId = "travel",
            channel = PaymentChannel.wechatPay,
            sourceLabel = "微信",
            occurredAt = t0.plusSeconds(9000).toString(),
            autoPostedAtMillis = t0.plusSeconds(9000).toEpochMilli(),
        )

        val linked = ClassificationEngine.linkRefundBindings(
            listOf(unrelatedPartial, partialRefund2, partialRefund1, order)
        )
        val updatedOrder = linked.first { it.id == "exp-taobao-1" }
        val updatedRef1 = linked.first { it.id == "ref-1" }
        val updatedRef2 = linked.first { it.id == "ref-2" }
        val updatedUnrelated = linked.first { it.id == "ref-unrelated" }

        // Original gross amount stays locked as FACT, while refundedAmount & netAmount update
        assertEquals(200.0, updatedOrder.amount, 0.001)
        assertEquals(80.0, updatedOrder.refundedAmount, 0.001)
        assertEquals(120.0, updatedOrder.netAmount, 0.001)
        assertFalse(updatedOrder.isFullyRefunded)
        assertEquals(setOf("ref-1", "ref-2"), updatedOrder.linkedRefundEntryIds.toSet())
        assertTrue(updatedRef1.isLinkedRefund)
        assertTrue(updatedRef2.isLinkedRefund)
        assertFalse(updatedUnrelated.isLinkedRefund)

        // Stats & budget use net expense (120) and do not double-count bound refunds as income,
        // while unbound refund (40) still counts in income safely.
        val book = LedgerBook(
            entries = linked,
            budgets = listOf(BudgetEnvelope(id = "b1", name = "总预算", limitAmount = 1000.0, isOverall = true)),
            assetAccounts = listOf(AssetAccount(id = "a1", name = "支付宝", channel = PaymentChannel.alipay, initialBalance = 500.0)),
        )
        val index = LedgerStatsEngine.buildIndex(book)
        val ym = YearMonth.from(LocalDate.now())
        val monthBucket = index.months.getValue(ym)
        assertEquals(120.0, monthBucket.expenseCny, 0.001)
        assertEquals(40.0, monthBucket.incomeCny, 0.001)

        val hero = LedgerStatsEngine.overallHeroBudget(book, LocalDate.now())!!
        assertEquals(120.0, hero.spent, 0.001)

        // If one refund is deleted, re-running linkRefundBindings cleanly restores netAmount to 150.0
        val afterDelete = ClassificationEngine.linkRefundBindings(linked.filterNot { it.id == "ref-2" })
        val orderAfterDelete = afterDelete.first { it.id == "exp-taobao-1" }
        assertEquals(50.0, orderAfterDelete.refundedAmount, 0.001)
        assertEquals(150.0, orderAfterDelete.netAmount, 0.001)
    }

    @Test
    fun `full refund zeroes net expense and keeps asset account cash balance exact`() = runTest {
        val t0 = LocalDate.now().atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant()
        val coat = LedgerEntry(
            id = "exp-coat",
            title = "优衣库外套",
            merchant = "优衣库",
            amount = 399.0,
            type = EntryType.expense,
            categoryId = "shopping",
            channel = PaymentChannel.wechatPay,
            occurredAt = t0.toString(),
        )
        val fullRefund = LedgerEntry(
            id = "ref-coat",
            title = "退款到账",
            merchant = "微信支付",
            amount = 399.0,
            type = EntryType.income,
            categoryId = "shopping",
            channel = PaymentChannel.wechatPay,
            occurredAt = t0.plusSeconds(1800).toString(),
        )

        val linked = ClassificationEngine.linkRefundBindings(listOf(fullRefund, coat))
        val updatedCoat = linked.first { it.id == "exp-coat" }
        assertTrue(updatedCoat.isFullyRefunded)
        assertEquals(0.0, updatedCoat.netAmount, 0.001)

        val book = LedgerBook(
            entries = linked,
            assetAccounts = listOf(
                AssetAccount(id = "wx", name = "微信零钱", channel = PaymentChannel.wechatPay, initialBalance = 1000.0)
            ),
        )
        assertEquals(0.0, Currencies.entryAmountInCny(updatedCoat, book.settings) ?: -1.0, 0.001)

        val queryEngine = LedgerQueryEngine(LocalAiEngine(android.app.Application()))
        val assetReply = queryEngine.answerQuestion("我的账户余额是多少", book)
        assertTrue(assetReply.replyText.contains("1,000.00"))
    }
}
