package com.aline.jier.jier

import com.aline.jier.jier.engine.AnomalyKind
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.engine.MerchantCanonicalizer
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class MerchantCanonicalizerTest {

    @Test
    fun `merges MCD store code and chinese branch into unified McDonald brand`() {
        assertEquals("麦当劳", MerchantCanonicalizer.canonicalize("MCD 03291"))
        assertEquals("麦当劳", MerchantCanonicalizer.canonicalize("麦当劳成都001店"))
        assertEquals("麦当劳", MerchantCanonicalizer.canonicalize("财付通-金拱门(中国)有限公司"))
        assertEquals("麦当劳", MerchantCanonicalizer.canonicalize("McDonald's HK #108"))
    }

    @Test
    fun `strips acquirer prefixes legal suffixes and unknown chain branch codes`() {
        assertEquals("星巴克", MerchantCanonicalizer.canonicalize("支付宝-STARBUCKS COFFEE 0412"))
        assertEquals("霸王茶姬", MerchantCanonicalizer.canonicalize("银联-CHAGEE(万象城店)"))
        assertEquals("7-ELEVEN", MerchantCanonicalizer.canonicalize("7-11 深圳南山店"))
        assertEquals("老娘舅", MerchantCanonicalizer.canonicalize("老娘舅杭州西湖002店"))
        assertEquals("木屋烧烤", MerchantCanonicalizer.canonicalize("木屋烧烤(南山海岸城分店)"))
        assertEquals("拼多多", MerchantCanonicalizer.canonicalize("财付通-拼多多平台商户"))
        assertEquals("", MerchantCanonicalizer.canonicalize("未识别商户"))
    }

    @Test
    fun `matchesMerchantFilter bridges English POS code and Chinese brand query`() {
        val posEntry = LedgerEntry(
            id = "e1",
            title = "银行卡消费",
            merchant = "MCD 03291",
            amount = 28.5,
            type = EntryType.expense,
        )
        val cnEntry = LedgerEntry(
            id = "e2",
            title = "午餐",
            merchant = "麦当劳成都001店",
            amount = 36.0,
            type = EntryType.expense,
        )

        assertTrue(MerchantCanonicalizer.matchesMerchantFilter(posEntry, "麦当劳"))
        assertTrue(MerchantCanonicalizer.matchesMerchantFilter(cnEntry, "MCD"))
        assertFalse(MerchantCanonicalizer.matchesMerchantFilter(posEntry, "肯德基"))
        assertEquals(MerchantCanonicalizer.groupKey(posEntry), MerchantCanonicalizer.groupKey(cnEntry))
    }

    @Test
    fun `duplicate anomaly detection and merchant cache unify across aliases`() {
        val now = Instant.parse("2026-12-16T04:00:00Z")
        val today = now.atZone(ZoneId.systemDefault()).toLocalDate()
        val e1 = LedgerEntry(
            id = "m1",
            title = "餐饮消费",
            merchant = "MCD 03291",
            amount = 39.0,
            type = EntryType.expense,
            occurredAt = now.toString(),
        )
        val e2 = LedgerEntry(
            id = "m2",
            title = "微信支付",
            merchant = "麦当劳成都001店",
            amount = 39.0,
            type = EntryType.expense,
            occurredAt = now.minusSeconds(180).toString(),
        )
        val book = LedgerBook(entries = listOf(e1, e2))
        val anomalies = LedgerStatsEngine.detectAnomalies(book, today = today)
        assertTrue(anomalies.any { it.kind == AnomalyKind.duplicate && it.summary.contains("麦当劳") })

        val cache = mapOf("麦当劳成都001店" to "food")
        assertEquals("food", MerchantCanonicalizer.lookupMerchantCategory(cache, "MCD 03291"))
    }
}
