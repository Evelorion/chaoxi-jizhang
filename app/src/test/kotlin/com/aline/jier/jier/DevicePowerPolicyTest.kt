package com.aline.jier.jier

import com.aline.jier.jier.engine.DevicePowerPolicy
import com.aline.jier.jier.engine.DevicePowerSnapshot
import com.aline.jier.jier.engine.PowerThrottleMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicePowerPolicyTest {

    private fun sampleCapture(id: String, postedAtMillis: Long) = LedgerCapture(
        id = id,
        title = "支付通知 $id",
        merchant = "麦当劳",
        counterpartyName = "",
        rawBody = "支付成功 25.00元",
        scenario = "merchantPayment",
        detailSummary = "",
        amount = 25.0,
        currency = "CNY",
        entryType = "expense",
        channel = "wechatPay",
        source = "wechat",
        capturedAt = "2026-12-16T08:00:00Z",
        postedAtMillis = postedAtMillis,
        confidence = 0.9,
        defaultCategoryId = "food",
        profileId = 0,
        mergeKey = "",
        relatedSources = emptyList(),
    )

    @Test
    fun `charging cool and above 30 percent enters turbo backlog mode`() {
        val plan = DevicePowerPolicy.evaluate(
            DevicePowerSnapshot(
                isCharging = true,
                batteryPercent = 65,
                batteryTempCelsius = 33.5,
                thermalStatus = 0,
                isPowerSaveMode = false,
            )
        )
        assertEquals(PowerThrottleMode.TURBO_CHARGING, plan.mode)
        assertTrue(plan.allowContinuousLoop)
        assertFalse(plan.realtimeOnly)
        assertTrue(plan.allowAmbiguousLlmRescue)
        assertEquals(DevicePowerPolicy.TURBO_BATCH_SIZE, plan.maxItemsPerCycle)
    }

    @Test
    fun `normal unplugged state processes single batch of 6`() {
        val plan = DevicePowerPolicy.evaluate(
            DevicePowerSnapshot(
                isCharging = false,
                batteryPercent = 58,
                batteryTempCelsius = 34.0,
                thermalStatus = 0,
                isPowerSaveMode = false,
            )
        )
        assertEquals(PowerThrottleMode.NORMAL, plan.mode)
        assertFalse(plan.allowContinuousLoop)
        assertFalse(plan.realtimeOnly)
        assertEquals(6, plan.maxItemsPerCycle)
    }

    @Test
    fun `high temperature or low battery defers historical backlog and keeps realtime priority`() {
        val now = 1_765_500_000_000L
        val realtimeNew = sampleCapture("rt-new", now - 15_000L)
        val realtimeSlightlyOlder = sampleCapture("rt-2m", now - 120_000L)
        val historical1 = sampleCapture("hist-1h", now - 3600_000L)
        val historical2 = sampleCapture("hist-3h", now - 3 * 3600_000L)
        val pending = listOf(historical2, realtimeSlightlyOlder, historical1, realtimeNew)

        val hotPlan = DevicePowerPolicy.evaluate(
            DevicePowerSnapshot(
                isCharging = true,
                batteryPercent = 80,
                batteryTempCelsius = 41.2,
                thermalStatus = 2,
                isPowerSaveMode = false,
            )
        )
        assertEquals(PowerThrottleMode.CONSERVE_REALTIME_ONLY, hotPlan.mode)
        assertTrue(hotPlan.realtimeOnly)
        assertFalse(hotPlan.allowAmbiguousLlmRescue)

        val hotSelected = DevicePowerPolicy.selectPrioritizedBatch(
            allPending = pending,
            stagedById = emptyMap(),
            plan = hotPlan,
            nowMillis = now,
        )
        // Only real-time notifications are digested (newest first); historical backlog is deferred
        assertEquals(listOf("rt-new", "rt-2m"), hotSelected.map { it.id })

        // Critical overheat (>= 43°C) also switches to zero-LLM fast path
        val criticalPlan = DevicePowerPolicy.evaluate(
            DevicePowerSnapshot(isCharging = false, batteryPercent = 50, batteryTempCelsius = 44.0)
        )
        assertTrue(criticalPlan.preferFastPathWithoutLlm)

        // Low battery (<= 20%) unplugged also defers historical backlog
        val lowBatPlan = DevicePowerPolicy.evaluate(
            DevicePowerSnapshot(isCharging = false, batteryPercent = 15, batteryTempCelsius = 30.0)
        )
        assertEquals(PowerThrottleMode.CONSERVE_REALTIME_ONLY, lowBatPlan.mode)

        // In normal mode, realtime notifications still jump to front ahead of historical backlog
        val normalPlan = DevicePowerPolicy.evaluate(
            DevicePowerSnapshot(isCharging = false, batteryPercent = 75, batteryTempCelsius = 30.0)
        )
        val normalSelected = DevicePowerPolicy.selectPrioritizedBatch(
            allPending = pending,
            stagedById = emptyMap(),
            plan = normalPlan,
            nowMillis = now,
        )
        assertEquals(listOf("rt-new", "rt-2m", "hist-1h", "hist-3h"), normalSelected.map { it.id })
    }
}
