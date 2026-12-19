package com.aline.jier.jier

import android.app.Application
import com.aline.jier.jier.ai.AiNotificationBrain
import com.aline.jier.jier.ai.validateBrainRescuedAmount
import com.aline.jier.jier.model.EntryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationBrainRescueTest {

    @Test
    fun `wechat bank official account and refund alerts are accepted while casual chat is rejected`() {
        val bankWechat = "招商银行信用卡 交易提醒：您尾号8821信用卡03月19日消费人民币36.50元"
        assertTrue(NotificationSourcePolicy.looksLikeChatPayment(bankWechat))

        val refundWechat = "微信支付 退款到账通知：瑞幸咖啡退款 18.50 元已退回零钱"
        assertTrue(NotificationSourcePolicy.looksLikeChatPayment(refundWechat))

        val autoDeductWechat = "微信支付 自动扣款成功：腾讯视频VIP自动续费 25.00 元"
        assertTrue(NotificationSourcePolicy.looksLikeChatPayment(autoDeductWechat))

        val casualChat = "老王: 昨天吃饭那 200 元我下周给你哈"
        assertFalse(NotificationSourcePolicy.looksLikeChatPayment(casualChat))
    }

    @Test
    fun `system and OEM SMS bank notifications are accepted while personal SMS is ignored`() {
        val app = Application()
        val icbcSms = "【工商银行】您尾号1234卡19日11:05线上支出(美团)28.60元，余额1,024.00元。"
        assertTrue(NotificationSourcePolicy.looksLikeChatPayment(icbcSms))
        assertTrue(NotificationSourcePolicy.isEnabled(app, "com.android.mms"))
        assertTrue(SourceRegistry.isKnown("com.android.mms"))
        assertTrue(SourceRegistry.isKnown("com.coloros.mms"))
        assertTrue(SourceRegistry.isKnown("com.huawei.message"))

        val parsed = NotificationParser.parse(
            packageName = "com.android.mms",
            profileId = 0,
            title = "95588",
            body = icbcSms,
            postedAt = 1_760_000_000_000L,
        )
        assertNotNull(parsed)
        assertEquals(28.60, parsed!!.amount ?: 0.0, 0.001)
        assertEquals("expense", parsed.entryType)

        val casualSms = "妈妈: 今晚回来吃饭顺便买 15 元豆腐"
        assertFalse(NotificationSourcePolicy.looksLikeChatPayment(casualSms))
    }

    @Test
    fun `paid receipts with coupon or discount wording are not blocked as ads and pick settled amount`() {
        val unionPayReceipt = "云闪付 订单总额 25.00 元，随机立减 2.00 元，实付 23.00 元"
        assertFalse("Real paid receipt with 立减 must not be killed as promo ad", NotificationPromoFilter.isPromoOrAd(unionPayReceipt))
        val money = MoneyParser.extract(unionPayReceipt)
        assertNotNull(money)
        assertEquals("Must pick 实付 23.00 instead of 总额 25.00 or 立减 2.00", 23.00, money!!.amount, 0.001)

        val autoCouponReceipt = "支付宝 自动扣款 15.00 元（已使用优惠券抵扣 3.00 元）"
        assertFalse(NotificationPromoFilter.isPromoOrAd(autoCouponReceipt))
        val parsed = NotificationParser.parse(
            packageName = "com.eg.android.AlipayGphone",
            profileId = 0,
            title = "支付宝",
            body = autoCouponReceipt,
            postedAt = 1_760_000_000_000L,
        )
        assertNotNull(parsed)
        assertEquals(15.00, parsed!!.amount ?: 0.0, 0.001)

        // Pure ad without execution signal is still blocked
        val purePromo = "云闪付 限时领最高88元立减优惠券，快来参与抽奖！"
        assertTrue(NotificationPromoFilter.isPromoOrAd(purePromo))
    }

    @Test
    fun `gemma brain full spectrum rescue validates real amounts across expense refund and foreign currency`() {
        val multiNumText = "招行掌上生活 尾号8821 原价38.00元 立减6.00元 本次扣账32.00元 余额520.00元"
        assertTrue(validateBrainRescuedAmount(32.0, multiNumText))
        assertFalse("Card tail 8821 must be rejected", validateBrainRescuedAmount(8821.0, multiNumText))
        assertFalse("Original price 38.00 must be rejected", validateBrainRescuedAmount(38.0, multiNumText))
        assertFalse("Discount 6.00 must be rejected", validateBrainRescuedAmount(6.0, multiNumText))
        assertFalse("Balance 520.00 must be rejected", validateBrainRescuedAmount(520.0, multiNumText))
        assertFalse("Hallucinated number 29.00 must be rejected", validateBrainRescuedAmount(29.0, multiNumText))

        val rawRefund = RawNotification(
            id = "raw-ref-1",
            packageName = "com.sankuai.meituan",
            sourceLabel = "美团",
            title = "美团订单退费提醒",
            body = "您的霸王茶姬订单已退回 HK$42.50 至原支付账户",
            profileId = 0,
            postedAtMillis = 1_760_000_000_000L,
            capturedAtMillis = 1_760_000_000_100L,
            status = "needs_amount",
            note = "",
        )
        val rescued = AiNotificationBrain.parseRescuedRawJson(
            reply = """{"tx":true,"k":"refund","a":42.50,"cur":"USD","m":"霸王茶姬","t":"霸王茶姬 退款","c":"餐饮"}""",
            raw = rawRefund,
        )
        assertNotNull(rescued)
        assertEquals(42.50, rescued!!.amount, 0.001)
        assertEquals("Currency must be grounded to HKD from text, ignoring hallucinated USD", "HKD", rescued.currency)
        assertEquals(EntryType.income, rescued.entryType)
        assertTrue(rescued.isRefund)
        assertEquals("food", rescued.categoryId)

        // Non-transaction rejected cleanly
        val rejected = AiNotificationBrain.parseRescuedRawJson(
            reply = """{"tx":false,"k":"expense","a":0.0,"m":"","t":"","c":"日常消费"}""",
            raw = rawRefund,
        )
        assertNull(rejected)
    }
}
