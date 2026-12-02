package com.aline.jier.jier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "买的是什么"识别测试。
 *
 * 淘宝下单 + 微信/支付宝付款会各来一条通知，合并之后要能带着商品名，
 * 千问才有依据把标题写成「淘宝 手机壳」、把分类判成购物而不是日常。
 */
class ItemNameTest {
    private fun parse(packageName: String, title: String, body: String): NotificationEvent? =
        NotificationParser.parse(
            packageName = packageName,
            profileId = 0,
            title = title,
            body = body,
            postedAt = 1_760_000_000_000L,
        )

    @Test
    fun taobaoNotificationCarriesItemName() {
        val event = parse(
            "com.taobao.taobao",
            "淘宝",
            "订单支付成功 ￥129.00 店铺：山野杂货店 商品：手机壳 卖家：夏曦晨光",
        )
        assertNotNull(event)
        event!!
        assertEquals("手机壳", event.itemName)
        assertEquals("山野杂货店", event.merchant)
        assertTrue(event.detailSummary.contains("商品：手机壳"))
    }

    @Test
    fun itemNameSurvivesCrossSourceMerge() {
        val taobao = parse(
            "com.taobao.taobao",
            "淘宝",
            "订单支付成功 ￥129.00 店铺：山野杂货店 商品：手机壳",
        )!!
        val capture = CaptureLinking.createCapture(taobao)
        assertEquals("手机壳", capture.itemName)

        val alipay = parse("com.eg.android.AlipayGphone", "支付宝", "你已成功付款 ￥129.00")!!
        val merged = CaptureLinking.mergeCapture(capture, alipay)
        assertEquals("手机壳", merged.itemName)
        assertEquals("山野杂货店", merged.merchant)
    }

    @Test
    fun paymentNotificationWithoutItemStaysEmpty() {
        val event = parse("com.tencent.mm", "微信支付", "付款成功 ￥38.00")!!
        assertEquals("", event.itemName)
        assertTrue(!event.detailSummary.contains("商品："))
    }
}
