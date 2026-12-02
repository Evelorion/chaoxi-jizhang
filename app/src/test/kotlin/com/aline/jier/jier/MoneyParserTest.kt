package com.aline.jier.jier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 币种识别测试。
 *
 * 之前所有金额都被当成人民币，USD 12.34 会记成 ¥12.34。
 * 这里把真机上常见的写法都跑一遍，确认币种不会被认错。
 */
class MoneyParserTest {
    private fun amount(text: String) = MoneyParser.extract(text)

    @Test
    fun chineseYuanStaysCny() {
        val money = amount("您账户尾号8821于19:36消费人民币36.80元")
        assertNotNull(money)
        assertEquals(36.80, money!!.amount, 0.001)
        assertEquals("CNY", money.currencyCode)
        assertFalse(money.assumed)
    }

    @Test
    fun dollarSignBecomesUsd() {
        val money = amount("Charged $12.34 at Starbucks")
        assertNotNull(money)
        assertEquals(12.34, money!!.amount, 0.001)
        assertEquals("USD", money.currencyCode)
    }

    @Test
    fun suffixCodeBecomesUsd() {
        val money = amount("Payment 12.34 USD completed")
        assertEquals(12.34, money!!.amount, 0.001)
        assertEquals("USD", money.currencyCode)
    }

    @Test
    fun usDollarPrefixWinsOverPlainDollar() {
        val money = amount("US$9.99 subscription")
        assertEquals(9.99, money!!.amount, 0.001)
        assertEquals("USD", money.currencyCode)
    }

    @Test
    fun hongKongDollarIsNotCny() {
        val money = amount("HK$88.00 paid")
        assertEquals(88.00, money!!.amount, 0.001)
        assertEquals("HKD", money.currencyCode)
    }

    @Test
    fun chineseHongKongWordIsHkd() {
        val money = amount("消费 88.00 港币")
        assertEquals(88.00, money!!.amount, 0.001)
        assertEquals("HKD", money.currencyCode)
    }

    @Test
    fun yenSymbolWithJapaneseContextIsJpy() {
        val money = amount("¥1,200 日元")
        assertEquals(1200.00, money!!.amount, 0.001)
        assertEquals("JPY", money.currencyCode)
    }

    @Test
    fun euroSymbolIsEur() {
        val money = amount("€12.50 coffee")
        assertEquals(12.50, money!!.amount, 0.001)
        assertEquals("EUR", money.currencyCode)
    }

    @Test
    fun thousandsSeparatorIsParsed() {
        val money = amount("消费 1,234.56 元")
        assertEquals(1234.56, money!!.amount, 0.001)
        assertEquals("CNY", money.currencyCode)
    }

    @Test
    fun missingCurrencyFallsBackToDefaultAndIsMarkedAssumed() {
        val money = amount("消费 88.00")
        assertNotNull(money)
        assertEquals(88.00, money!!.amount, 0.001)
        assertEquals("CNY", money.currencyCode)
        assertTrue(money.assumed)
    }

    @Test
    fun emptyTextHasNoAmount() {
        assertNull(amount(" "))
        assertNull(amount("今天天气不错"))
    }

    @Test
    fun notificationCarriesCurrencyAndFormattedSummary() {
        val event = NotificationParser.parse(
            packageName = "com.icbc",
            profileId = 0,
            title = "工商银行",
            body = "您尾号8821的卡消费 12.34 USD",
            postedAt = 1_760_000_000_000L,
        )
        assertNotNull(event)
        event!!
        assertEquals("USD", event.currency)
        assertEquals(12.34, event.amount!!, 0.001)
        assertTrue(event.detailSummary.contains("US\$12.34"))
        assertTrue(event.detailSummary.contains("美元"))
    }

    @Test
    fun unknownPackageCanStillBeCapturedAsOtherPay() {
        val event = NotificationParser.parse(
            packageName = "com.example.newbank",
            profileId = 0,
            title = "NewBank",
            body = "支付成功 HK$20.00",
            postedAt = 1_760_000_000_000L,
            sourceOverride = SourceRegistry.SOURCE_OTHER_PAY,
        )
        assertNotNull(event)
        assertEquals("otherPay", event!!.source)
        assertEquals("HKD", event.currency)
        assertEquals(20.0, event.amount!!, 0.001)
    }

    @Test
    fun currencyIsKeptWhenCapturesMerge() {
        val base = NotificationParser.parse(
            packageName = "com.icbc",
            profileId = 0,
            title = "工商银行",
            body = "消费 12.34 USD",
            postedAt = 1_760_000_000_000L,
        )!!
        val capture = CaptureLinking.createCapture(base)
        assertEquals("USD", capture.currency)

        val wechat = NotificationParser.parse(
            packageName = "com.tencent.mm",
            profileId = 0,
            title = "微信支付",
            body = "付款成功 12.34",
            postedAt = 1_760_000_005_000L,
        )!!
        val merged = CaptureLinking.mergeCapture(capture, wechat)
        // 微信那条没写币种（默认人民币），合并时不能把美元改回人民币。
        assertEquals("USD", merged.currency)
    }

    @Test
    fun differentCurrenciesDoNotMerge() {
        val usd = NotificationParser.parse(
            packageName = "com.tencent.mm",
            profileId = 7,
            title = "微信支付",
            body = "付款成功 $5.00",
            postedAt = 1_760_000_000_000L,
        )!!
        val capturedUsd = CaptureLinking.createCapture(usd)
        val cny = NotificationParser.parse(
            packageName = "com.tencent.mm",
            profileId = 7,
            title = "微信支付",
            body = "付款成功 ¥5.00",
            postedAt = 1_760_000_010_000L,
        )!!
        assertFalse(CaptureLinking.matchesCapture(capturedUsd, cny))
    }

    @Test
    fun sourceRegistryKnowsCommonBanks() {
        assertEquals("bank", SourceRegistry.lookup("com.cmbchina")?.source)
        assertEquals("wallet", SourceRegistry.lookup("com.unionpay")?.source)
        assertEquals("招商银行", SourceRegistry.labelFor("com.cmbchina"))
        assertNull(SourceRegistry.lookup("com.example.nothing"))
    }
}
