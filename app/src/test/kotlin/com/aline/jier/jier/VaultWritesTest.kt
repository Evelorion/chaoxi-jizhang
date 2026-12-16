package com.aline.jier.jier

import com.aline.jier.jier.ai.BrainDecision
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.ui.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class VaultWritesTest {
    @Test fun failedSaveKeepsStaged() = runTest {
        var acknowledged = false
        val result = runCatching {
            VaultWrites().persist({ error("disk full") }, { acknowledged = true })
        }
        assertTrue(result.isFailure)
        assertFalse(acknowledged)
    }

    @Test fun slowWriteCannotOverwriteNewerSave() = runTest {
        val writes = VaultWrites()
        val events = mutableListOf<String>()
        val first = launch { writes.persist({ delay(300); events.add("saved") }, { events.add("ack") }) }
        val second = launch { writes.persist({ events.add("edited") }) }
        first.join()
        second.join()
        assertEquals(listOf("saved", "ack", "edited"), events)
    }

    @Test fun retryDoesNotDuplicateAndStaleCloudResultCannotReplaceCapture() {
        val cap = LedgerCapture("test-id","消费","早餐店",rawBody="支付成功 18.00元",
            scenario="",detailSummary="",amount=18.0,entryType="expense",channel="wechat",
            source="wechat",capturedAt="2026-12-01T08:00:00Z",postedAtMillis=1796112000000L,
            confidence=0.99,defaultCategoryId="food",profileId=0,mergeKey="test-id",relatedSources=emptyList())
        val decision = BrainDecision(cap,"早餐","早餐店","","food",0.99,emptyList(),"",
            usedLlm=true,fixedRule=false,usedCorrectionMemory=false,reasoning="",latencyMs=1)
        val base = LedgerBook()
        val saved = applyStaged(base,listOf(decision))
        assertFalse(isCurrentSnapshot(base,saved))
        assertEquals(18.0,saved.entries.single().amount,0.001)
        assertEquals("test-id",applyStaged(saved,listOf(decision)).entries.single().id)
    }

    @Test fun outOfOrderVersionedPersistNeverClobbersNewerSnapshot() = runTest {
        val writes = VaultWrites()
        val v1 = writes.nextVersion()
        val v2 = writes.nextVersion()
        var diskSnapshot = "empty"
        var v1Acked = false

        // Simulate v2 coroutine acquiring mutex before v1
        val savedV2 = writes.persistVersion(v2, save = { diskSnapshot = "book-v2" })
        val savedV1 = writes.persistVersion(
            v1,
            save = { diskSnapshot = "book-v1" },
            acknowledge = { v1Acked = true },
        )

        assertTrue(savedV2)
        assertFalse(savedV1)
        assertEquals("book-v2", diskSnapshot)
        assertTrue(v1Acked)
    }
}
