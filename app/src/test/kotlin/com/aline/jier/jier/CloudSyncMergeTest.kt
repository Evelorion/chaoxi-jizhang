package com.aline.jier.jier

import com.aline.jier.jier.data.CloudSyncEngine
import com.aline.jier.jier.model.BudgetEnvelope
import com.aline.jier.jier.model.CustomCategory
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.VaultSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSyncMergeTest {
    @Test
    fun `mergeBooks preserves union of entries budgets and custom categories`() {
        val local = LedgerBook(
            entries = listOf(
                LedgerEntry(
                    id = "e1",
                    title = "手机本地修改标题",
                    merchant = "瑞幸咖啡",
                    amount = 18.0,
                    categoryId = "food",
                    occurredAt = "2026-12-01T09:00:00Z",
                    manualOverrideFields = listOf("title", "categoryId"),
                ),
                LedgerEntry(
                    id = "e2",
                    title = "地铁通勤",
                    amount = 6.0,
                    categoryId = "mobility",
                    occurredAt = "2026-12-02T08:10:00Z",
                ),
            ),
            budgets = listOf(BudgetEnvelope(id = "b1", categoryId = "food", name = "餐饮", limitAmount = 1200.0)),
            settings = VaultSettings(
                customCategories = listOf(
                    CustomCategory(id = "custom_tea", name = "奶茶", type = EntryType.expense, emoji = "🧋"),
                ),
            ),
        )

        val remote = LedgerBook(
            entries = listOf(
                LedgerEntry(
                    id = "e1",
                    title = "原始抓取",
                    merchant = "瑞幸",
                    amount = 18.0,
                    categoryId = "daily",
                    occurredAt = "2026-12-01T09:00:00Z",
                ),
                LedgerEntry(
                    id = "e3",
                    title = "Web端补充消费",
                    merchant = "Steam",
                    amount = 98.0,
                    categoryId = "entertainment",
                    occurredAt = "2026-12-02T12:00:00Z",
                ),
            ),
            budgets = listOf(BudgetEnvelope(id = "b2", categoryId = "entertainment", name = "娱乐", limitAmount = 500.0)),
            settings = VaultSettings(
                customCategories = listOf(
                    CustomCategory(id = "custom_game", name = "游戏", type = EntryType.expense, emoji = "🎮"),
                ),
            ),
        )

        val merged = CloudSyncEngine.mergeBooks(local, remote)
        assertEquals(3, merged.entries.size)
        assertEquals("手机本地修改标题", merged.entries.first { it.id == "e1" }.title)
        assertTrue(merged.entries.any { it.id == "e3" && it.merchant == "Steam" })
        assertEquals(2, merged.budgets.size)
        assertEquals(2, merged.settings.customCategories.size)
    }

    @Test
    fun `normalizeBaseUrl trims trailing slash and requires http scheme`() {
        assertEquals("https://ledger.example.com", CloudSyncEngine.normalizeBaseUrl(" https://ledger.example.com/ "))
    }
}
