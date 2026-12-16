package com.aline.jier.jier.ai

import org.junit.Assert.*
import org.junit.Test

class GemmaLedgerTest {
    @Test fun useOnlyPaidAmount() {
        val body = "尾号1234 原价30元 实付￥18.50元 余额900元"
        assertTrue(confirmedExpense(18.5, body))
        for (n in listOf(30.0, 900.0, 1234.0, 8.5)) assertFalse(confirmedExpense(n, body))
    }
    @Test fun rejectAmbiguousOrWrongDirection() {
        for (text in listOf("退款到账","收款","转账","待支付","美元","已撤销","扣款失败","实付12元")) {
            assertFalse(text, confirmedExpense(18.0, "支付成功18元 $text"))
        }
    }
    @Test fun rejectAlteredTotals() {
        assertTrue(preservesStats("3笔共58元","共3笔，合计58元"))
        assertFalse(preservesStats("3笔共58元","3笔合计85元"))
        assertFalse(preservesStats("3笔共58元","3笔合计58元，同比+10%"))
    }
}
