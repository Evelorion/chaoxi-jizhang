package com.aline.jier.jier

import android.app.Application
import com.aline.jier.jier.ai.LedgerQueryEngine
import com.aline.jier.jier.ai.LocalAiEngine
import com.aline.jier.jier.ai.PendingChatAction
import com.aline.jier.jier.ai.QueryIntent
import com.aline.jier.jier.data.VaultStorage
import com.aline.jier.jier.engine.AnomalyKind
import com.aline.jier.jier.engine.ClassificationEngine
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.model.BudgetEnvelope
import com.aline.jier.jier.model.CustomCategory
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.PaymentChannel
import com.aline.jier.jier.model.VaultSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

class AuditEdgeCasesTest {

    @Test
    fun `migrateBook links historical unlinked refunds and computes netAmount immediately`() {
        val storage = VaultStorage(Application())
        val baseTime = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()
        val rawHistoricalBook = LedgerBook(
            entries = listOf(
                LedgerEntry(
                    id = "hist-exp-1",
                    title = "淘宝 蓝牙耳机",
                    merchant = "淘宝",
                    amount = 200.0,
                    type = EntryType.expense,
                    categoryId = "shopping",
                    channel = PaymentChannel.alipay,
                    occurredAt = baseTime.toString(),
                    refundedAmount = 0.0,
                    linkedRefundEntryIds = emptyList(),
                ),
                LedgerEntry(
                    id = "hist-ref-1",
                    title = "淘宝退款",
                    merchant = "淘宝",
                    note = "订单部分退款成功",
                    amount = 50.0,
                    type = EntryType.income,
                    categoryId = "shopping",
                    channel = PaymentChannel.alipay,
                    occurredAt = baseTime.plusSeconds(3600).toString(),
                    linkedRefundEntryIds = emptyList(),
                ),
            ),
        )

        val migrated = storage.migrateBook(rawHistoricalBook)
        val expense = migrated.entries.first { it.id == "hist-exp-1" }
        val refund = migrated.entries.first { it.id == "hist-ref-1" }

        assertEquals(50.0, expense.refundedAmount, 0.001)
        assertEquals(150.0, expense.netAmount, 0.001)
        assertTrue(expense.linkedRefundEntryIds.contains("hist-ref-1"))
        assertTrue(refund.isLinkedRefund)
    }

    @Test
    fun `buildReportArtifacts includes custom categories refund columns and dot decimals under comma locale`() {
        val storage = VaultStorage(Application())
        val prevLocale = Locale.getDefault()
        val nowIso = LocalDate.now().atTime(10, 30).atZone(ZoneId.systemDefault()).toInstant().toString()
        try {
            Locale.setDefault(Locale.FRANCE) // Uses ',' as decimal separator in default locale!
            val customCat = CustomCategory(id = "custom_coffee", name = "精品咖啡", type = EntryType.expense, emoji = "☕")
            val entries = ClassificationEngine.linkRefundBindings(
                listOf(
                    LedgerEntry(
                        id = "c1",
                        title = "Manner 拿铁",
                        merchant = "Manner",
                        amount = 25.50,
                        type = EntryType.expense,
                        categoryId = "custom_coffee",
                        occurredAt = nowIso,
                    ),
                    LedgerEntry(
                        id = "c2",
                        title = "Manner 退款",
                        merchant = "Manner",
                        note = "退款成功",
                        amount = 5.50,
                        type = EntryType.income,
                        categoryId = "custom_coffee",
                        occurredAt = nowIso,
                    ),
                )
            )
            val book = LedgerBook(
                entries = entries,
                budgets = listOf(BudgetEnvelope(id = "b1", categoryId = "custom_coffee", name = "咖啡预算", limitAmount = 100.0)),
                settings = VaultSettings(customCategories = listOf(customCat)),
            )

            val artifacts = storage.buildReportArtifacts(book)
            val categoryCsv = artifacts[0].content
            val entriesCsv = artifacts[1].content

            assertTrue("Custom category should be exported in category report", categoryCsv.contains(",精品咖啡,"))
            assertTrue("Net spent 20.00 and 20.00% usage rate must use dot decimal even in FR locale", categoryCsv.contains(",20.00,100.00,20.00%,1"))

            val lines = entriesCsv.trim().lines()
            assertTrue(lines.first().endsWith(",note,refunded_amount,net_amount"))
            val expenseRow = lines.first { it.contains("Manner 拿铁") }
            assertEquals("17 CSV columns expected (no comma-decimal corruption)", 17, expenseRow.split(",").size)
            assertTrue(expenseRow.contains(",精品咖啡,"))
            assertTrue(expenseRow.endsWith(",5.50,20.00"))
        } finally {
            Locale.setDefault(prevLocale)
        }
    }

    @Test
    fun `detectAnomalies ignores fully refunded duplicate charges`() {
        val today = LocalDate.now()
        val t1 = today.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant()
        val t2 = t1.plusSeconds(120)
        val t3 = t1.plusSeconds(180)
        val entries = ClassificationEngine.linkRefundBindings(
            listOf(
                LedgerEntry(
                    id = "dup-cancelled",
                    title = "星巴克",
                    merchant = "星巴克",
                    amount = 38.0,
                    type = EntryType.expense,
                    categoryId = "food",
                    occurredAt = t1.toString(),
                ),
                LedgerEntry(
                    id = "dup-refund",
                    title = "星巴克退款",
                    merchant = "星巴克",
                    note = "订单取消退款成功",
                    amount = 38.0,
                    type = EntryType.income,
                    categoryId = "food",
                    occurredAt = t2.toString(),
                ),
                LedgerEntry(
                    id = "dup-valid",
                    title = "星巴克",
                    merchant = "星巴克",
                    amount = 38.0,
                    type = EntryType.expense,
                    categoryId = "food",
                    occurredAt = t3.toString(),
                ),
            )
        )
        val anomalies = LedgerStatsEngine.detectAnomalies(LedgerBook(entries = entries), today)
        assertFalse(
            "An order that was already fully refunded should not trigger a duplicate charge alert",
            anomalies.any { it.kind == AnomalyKind.duplicate },
        )
    }

    @Test
    fun `multi turn context manager handles punctuation dimension switching and compare follow up`() = runTest {
        val today = LocalDate.now()
        val thisMonthDay = YearMonth.from(today).atDay(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
        val lastYm = YearMonth.from(today).minusMonths(1)
        val lastMonthDay = lastYm.atDay(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
        val todayNoon = today.atTime(13, 0).atZone(ZoneId.systemDefault()).toInstant().toString()

        val book = LedgerBook(
            entries = listOf(
                LedgerEntry(id = "e1", title = "麦当劳 午餐", merchant = "麦当劳", amount = 40.0, categoryId = "food", occurredAt = thisMonthDay),
                LedgerEntry(id = "e2", title = "麦当劳 晚餐", merchant = "麦当劳", amount = 25.0, categoryId = "food", occurredAt = lastMonthDay),
                LedgerEntry(id = "e3", title = "星巴克 拿铁", merchant = "星巴克", amount = 36.0, categoryId = "food", occurredAt = lastMonthDay),
                LedgerEntry(id = "e4", title = "优衣库 T恤", merchant = "优衣库", amount = 99.0, categoryId = "shopping", occurredAt = lastMonthDay),
                LedgerEntry(id = "e5", title = "滴滴 快车", merchant = "滴滴", amount = 18.0, categoryId = "mobility", occurredAt = todayNoon),
            ),
        )

        val engine = LedgerQueryEngine(LocalAiEngine(Application()))

        // Turn 1: 这个月麦当劳花了多少？（带中文问号）
        val r1 = engine.answerQuestion("这个月麦当劳花了多少？", book)
        assertEquals("麦当劳", r1.resolvedSpec?.merchant)
        assertTrue(r1.replyText.contains("40.00"))

        // Turn 2: 上个月呢？（继承 merchant=麦当劳，切换时间到上月，不因问号失效）
        val r2 = engine.answerQuestion("上个月呢？", book)
        assertEquals("麦当劳", r2.resolvedSpec?.merchant)
        assertEquals(lastYm.atDay(1), r2.resolvedSpec?.startDate)
        assertTrue(r2.replyText.contains("25.00"))

        // Turn 3: 星巴克呢？（继承时间=上月，替换 merchant=星巴克）
        val r3 = engine.answerQuestion("星巴克呢？", book)
        assertEquals("星巴克", r3.resolvedSpec?.merchant)
        assertEquals(lastYm.atDay(1), r3.resolvedSpec?.startDate)
        assertTrue(r3.replyText.contains("36.00"))

        // Turn 4: 餐饮呢？（切换到分类维度，必须清空上一轮的 merchant=星巴克，合计上月餐饮 25+36=61）
        val r4 = engine.answerQuestion("餐饮呢？", book)
        assertNull(r4.resolvedSpec?.merchant)
        assertEquals("food", r4.resolvedSpec?.categoryId)
        assertTrue(r4.replyText.contains("61.00"))

        // Turn 5: 优衣库呢？（从分类切换回跨分类商户优衣库，必须清空 categoryId=food 才能命中 shopping 下的 99 元！）
        val r5 = engine.answerQuestion("优衣库呢？", book)
        assertEquals("优衣库", r5.resolvedSpec?.merchant)
        assertNull(r5.resolvedSpec?.categoryId)
        assertTrue(r5.replyText.contains("99.00"))

        // Turn 6: 今天一共花了多少？（全新查询 continueContext=false，不粘连优衣库）
        val r6 = engine.answerQuestion("今天一共花了多少？", book)
        assertFalse(r6.resolvedSpec?.continueContext == true)
        assertNull(r6.resolvedSpec?.merchant)
        assertNull(r6.resolvedSpec?.categoryId)

        // Turn 7 -> Turn 8: 「这个月在餐饮花了多少？」->「对比上个月呢？」（AskAiScreen 首页示例对话）
        val r7 = engine.answerQuestion("这个月在餐饮花了多少？", book)
        assertEquals("food", r7.resolvedSpec?.categoryId)
        val r8 = engine.answerQuestion("对比上个月呢？", book)
        assertEquals(QueryIntent.compare, r8.resolvedSpec?.intent)
        assertEquals("food", r8.resolvedSpec?.categoryId)
        assertEquals(YearMonth.from(today).atDay(1), r8.resolvedSpec?.startDate)

        // Write action: Delete & Multi-draft Add produce PendingChatAction cleanly
        val delRes = engine.answerQuestion("删除刚才那笔滴滴", book)
        assertTrue(delRes.pendingAction is PendingChatAction.Delete)
        assertEquals("e5", (delRes.pendingAction as PendingChatAction.Delete).entry.id)

        val multiAdd = engine.answerQuestion("记一笔午饭32元，打车19元", book)
        assertNotNull(multiAdd.pendingAction)
        assertEquals(2, (multiAdd.pendingAction as PendingChatAction.Add).drafts.size)
    }
}
