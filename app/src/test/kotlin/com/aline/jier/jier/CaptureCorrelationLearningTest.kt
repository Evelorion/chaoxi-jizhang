package com.aline.jier.jier

import com.aline.jier.jier.engine.ClassificationEngine
import com.aline.jier.jier.model.CaptureTemplate
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.NEEDS_REVIEW_TAG
import com.aline.jier.jier.model.PaymentChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureCorrelationLearningTest {

    private fun makeCapture(
        id: String,
        source: String,
        channel: String,
        merchant: String,
        amount: Double,
        postedAtMillis: Long,
        rawBody: String,
    ) = LedgerCapture(
        id = id,
        title = "$merchant 消费",
        merchant = merchant,
        counterpartyName = merchant,
        rawBody = rawBody,
        scenario = "merchantPayment",
        detailSummary = rawBody,
        amount = amount,
        currency = "CNY",
        entryType = "expense",
        channel = channel,
        source = source,
        capturedAt = "2026-12-16T08:00:00Z",
        postedAtMillis = postedAtMillis,
        confidence = 0.9,
        defaultCategoryId = "food",
        profileId = 0,
        mergeKey = "",
        relatedSources = emptyList(),
    )

    @Test
    fun `same price different named merchants do not mismerge even across wechat and bank`() {
        val t0 = 1_765_000_000_000L
        val mcdWechat = makeCapture(
            id = "c-mcd",
            source = "wechat",
            channel = "wechatPay",
            merchant = "麦当劳",
            amount = 20.0,
            postedAtMillis = t0,
            rawBody = "微信支付 麦当劳 20.00元",
        )
        val lawsonBank = makeCapture(
            id = "c-lawson",
            source = "bank",
            channel = "bankCard",
            merchant = "罗森",
            amount = 20.0,
            postedAtMillis = t0 + 20_000L,
            rawBody = "招商银行尾号8821于罗森消费人民币20.00元",
        )

        var book = ClassificationEngine.applyCaptureToBook(
            book = LedgerBook(),
            capture = mcdWechat,
            aiFields = null,
            ruleVerdict = ClassificationEngine.ruleVerdictForCapture(mcdWechat, LedgerBook()),
            usedTemplate = false,
            usedCache = false,
        )
        book = ClassificationEngine.applyCaptureToBook(
            book = book,
            capture = lawsonBank,
            aiFields = null,
            ruleVerdict = ClassificationEngine.ruleVerdictForCapture(lawsonBank, book),
            usedTemplate = false,
            usedCache = false,
        )

        assertEquals("Distinct brands must remain two separate entries", 2, book.entries.size)
    }

    @Test
    fun `ambiguous tied high score candidates refuse to merge rather than guessing`() {
        val t0 = 1_765_000_000_000L
        val e1 = LedgerEntry(
            id = "w1",
            title = "微信支付",
            merchant = "微信",
            amount = 35.0,
            currency = "CNY",
            type = EntryType.expense,
            channel = PaymentChannel.wechatPay,
            sourceLabel = "微信",
            autoCaptured = true,
            autoProfileId = 0,
            autoPostedAtMillis = t0,
        )
        val e2 = e1.copy(id = "w2", autoPostedAtMillis = t0 + 5_000L)
        val bankCap = makeCapture(
            id = "b1",
            source = "bank",
            channel = "bankCard",
            merchant = "未识别商户",
            amount = 35.0,
            postedAtMillis = t0 + 15_000L,
            rawBody = "尾号8821消费人民币35.00元",
        )

        val book = ClassificationEngine.applyCaptureToBook(
            book = LedgerBook(entries = listOf(e1, e2)),
            capture = bankCap,
            aiFields = null,
            ruleVerdict = ClassificationEngine.ruleVerdictForCapture(bankCap, LedgerBook()),
            usedTemplate = false,
            usedCache = false,
        )

        // Two equally strong >=90 candidates: refuse to merge into either (3 entries total)
        assertEquals(3, book.entries.size)
    }

    @Test
    fun `learns delay profile and sequence on merge and expands future merge window`() {
        val t0 = 1_765_000_000_000L
        val wechatCap = makeCapture(
            id = "wx-1",
            source = "wechat",
            channel = "wechatPay",
            merchant = "星巴克",
            amount = 38.0,
            postedAtMillis = t0,
            rawBody = "微信支付 星巴克 38.00元",
        )
        // First bank notification arrives 150s later (within 180s base window) -> learns 150s
        val bankCap1 = makeCapture(
            id = "bk-1",
            source = "bank",
            channel = "bankCard",
            merchant = "未识别商户",
            amount = 38.0,
            postedAtMillis = t0 + 150_000L,
            rawBody = "招商银行尾号8821财付通消费人民币38.00元",
        )

        var book = ClassificationEngine.applyCaptureToBook(
            book = LedgerBook(captureDelayProfile = mapOf("bank" to 260_000)),
            capture = wechatCap,
            aiFields = null,
            ruleVerdict = ClassificationEngine.ruleVerdictForCapture(wechatCap, LedgerBook()),
            usedTemplate = false,
            usedCache = false,
        )
        // With learned 260s bank delay (> 180s base window), a 240s delayed bank notice merges cleanly!
        val slowBankCap = bankCap1.copy(postedAtMillis = t0 + 240_000L)
        book = ClassificationEngine.applyCaptureToBook(
            book = book,
            capture = slowBankCap,
            aiFields = null,
            ruleVerdict = ClassificationEngine.ruleVerdictForCapture(slowBankCap, book),
            usedTemplate = false,
            usedCache = false,
        )

        assertEquals(1, book.entries.size)
        assertEquals(260_000, book.captureDelayProfile["bank"])
        assertEquals(1, book.captureSequence["wechat>bank"])
        assertTrue(ClassificationEngine.formatPipelineLearningSummary(book).contains("银行通知最晚延迟 260 秒"))
    }

    @Test
    fun `user category edit downgrades wrong template trust and removes needs review tag`() {
        val skel = "bank|expense|您尾号#消费人民币#元"
        val entry = LedgerEntry(
            id = "e-review",
            title = "盒马鲜生",
            merchant = "上海盒马网络科技有限公司",
            amount = 68.0,
            type = EntryType.expense,
            categoryId = "shopping",
            channel = PaymentChannel.bankCard,
            sourceLabel = "银行",
            tags = listOf("银行", NEEDS_REVIEW_TAG),
            autoCaptured = true,
        )
        val initialBook = LedgerBook(
            entries = listOf(entry),
            captureTemplates = mapOf(skel to CaptureTemplate(categoryId = "shopping", hits = 4, misses = 0)),
        )
        assertTrue(initialBook.captureTemplates.getValue(skel).trusted)

        val learned = ClassificationEngine.learnFromUserCategoryEdit(
            book = initialBook,
            entry = entry,
            newCategoryId = "food",
            previousCategoryId = "shopping",
        )

        assertEquals("food", learned.merchantCategories["盒马"])
        assertFalse("Template with miss must lose trust", learned.captureTemplates.getValue(skel).trusted)
        assertEquals(1, learned.captureTemplates.getValue(skel).misses)
        assertFalse(learned.entries.single().needsReview)
    }
}
