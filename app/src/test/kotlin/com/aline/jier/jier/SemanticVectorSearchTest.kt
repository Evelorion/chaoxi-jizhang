package com.aline.jier.jier

import com.aline.jier.jier.ai.LedgerQueryEngine
import com.aline.jier.jier.ai.LocalAiEngine
import com.aline.jier.jier.ai.SemanticConceptIndex
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.PaymentChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class SemanticVectorSearchTest {

    private fun engine() = LedgerQueryEngine(LocalAiEngine(android.app.Application()))

    @Test
    fun `tokenizer preserves single hanzi pure numbers bigrams and short whole words`() {
        val eng = engine()
        val singleChar = eng.tokenize("猫")
        assertEquals(listOf("猫"), singleChar)

        val amountTokens = eng.tokenize("淘宝 手机壳 39.00元")
        assertTrue("39.00" in amountTokens)
        assertTrue("39" in amountTokens)
        assertTrue("手机" in amountTokens)
        assertTrue("机壳" in amountTokens)
        assertTrue("手机壳" in amountTokens)
    }

    @Test
    fun `dense concept vector and hybrid search resolve cross word semantics without false positives`() {
        val now = Instant.now().toString()
        val entries = listOf(
            LedgerEntry(
                id = "e-phone-case",
                title = "淘宝购物",
                merchant = "极客数码配件店",
                note = "iPhone 磁吸保护套",
                amount = 39.0,
                type = EntryType.expense,
                categoryId = "digital",
                channel = PaymentChannel.alipay,
                fundingAccount = "招商银行 ••8821",
                occurredAt = now,
            ),
            LedgerEntry(
                id = "e-cat-food",
                title = "皇家成猫粮 2kg",
                merchant = "波奇宠物专营",
                amount = 128.0,
                type = EntryType.expense,
                categoryId = "pets",
                occurredAt = now,
            ),
            LedgerEntry(
                id = "e-local-taxi",
                title = "蓉城客运服务",
                merchant = "川A巡游车",
                amount = 24.0,
                type = EntryType.expense,
                categoryId = "mobility",
                occurredAt = now,
            ),
            LedgerEntry(
                id = "e-pharmacy",
                title = "布洛芬缓释胶囊",
                merchant = "益丰大药房",
                amount = 16.5,
                type = EntryType.expense,
                categoryId = "health",
                occurredAt = now,
            ),
            LedgerEntry(id = "e-coffee-1", title = "冰美式", merchant = "Manner", amount = 15.0, categoryId = "food", occurredAt = now),
            LedgerEntry(id = "e-coffee-2", title = "生椰拿铁", merchant = "瑞幸咖啡", amount = 9.9, categoryId = "food", occurredAt = now),
        )
        val book = LedgerBook(entries = entries)
        val eng = engine()

        // 1. "手机配件" -> hits "极客数码配件店"
        val accessoryHits = eng.searchFuzzy("前几天买手机配件那笔钱", book)
        assertTrue(accessoryHits.isNotEmpty())
        assertEquals("e-phone-case", accessoryHits.first().id)

        // 2. Cross-word zero-character-overlap semantic query: "给主子买的东西" -> hits "皇家成猫粮 2kg"
        val petVecCosine = SemanticConceptIndex.denseCosine(
            SemanticConceptIndex.embedText("给主子买的东西"),
            SemanticConceptIndex.embedEntry(entries[1]),
        )
        assertTrue("Expected positive dense concept cosine, got $petVecCosine", petVecCosine > 0.5)
        val catHits = eng.searchFuzzy("给主子买的东西", book)
        assertTrue(catHits.isNotEmpty())
        assertEquals("e-cat-food", catHits.first().id)

        // 3. "打车" -> hits "mobility" (出行) category entry even without literal word "打车"/"滴滴"
        val rideHits = eng.searchFuzzy("打车", book)
        assertTrue(rideHits.any { it.id == "e-local-taxi" })

        // 4. Single-char query "药" & funding account tail "8821" work cleanly
        assertEquals("e-pharmacy", eng.searchFuzzy("药", book).firstOrNull()?.id)
        assertEquals("e-phone-case", eng.searchFuzzy("8821", book).firstOrNull()?.id)

        // 5. Candidate cap <= 5 & completely unrelated query returns empty
        assertTrue(eng.searchFuzzy("喝咖啡", book).size <= 5)
        assertTrue(eng.searchFuzzy("恐龙化石火星船票", book).isEmpty())
    }
}
