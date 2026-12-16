package com.aline.jier.jier.engine

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.aline.jier.jier.LedgerCapture
import com.aline.jier.jier.ai.BrainDecision
import java.util.Locale
import kotlin.math.abs

enum class PowerThrottleMode(val label: String) {
    /** 充电中 + 温度正常 + 电量 > 30%：允许连续批量高速消化历史积压 */
    TURBO_CHARGING("充电高速批处理"),
    /** 普通状态：每次最多消化一批（6 条），实时通知优先 */
    NORMAL("常规均衡单批"),
    /** 高温 / 低电量 / 省电模式：只消化实时支付通知，历史积压自动延后 */
    CONSERVE_REALTIME_ONLY("温控低电仅实时"),
}

data class DevicePowerSnapshot(
    val isCharging: Boolean = false,
    val batteryPercent: Int = 80,
    val batteryTempCelsius: Double = 31.0,
    val thermalStatus: Int = 0,
    val isPowerSaveMode: Boolean = false,
) {
    val isOverheated: Boolean
        get() = batteryTempCelsius >= DevicePowerPolicy.HIGH_TEMP_CELSIUS ||
            thermalStatus >= DevicePowerPolicy.THERMAL_MODERATE_LEVEL

    val isCriticallyOverheated: Boolean
        get() = batteryTempCelsius >= DevicePowerPolicy.CRITICAL_TEMP_CELSIUS ||
            thermalStatus >= DevicePowerPolicy.THERMAL_SEVERE_LEVEL

    val isLowBattery: Boolean
        get() = batteryPercent in 0..DevicePowerPolicy.LOW_BATTERY_PERCENT
}

data class DrainExecutionPlan(
    val mode: PowerThrottleMode,
    val maxItemsPerCycle: Int,
    val allowContinuousLoop: Boolean,
    val realtimeOnly: Boolean,
    val allowAmbiguousLlmRescue: Boolean,
    val preferFastPathWithoutLlm: Boolean,
    val reason: String,
)

/**
 * 温度与电量自适应调度策略（严格实现 docs/05 §7 与 docs/06 §6 规划）：
 * - 充电中 + 温度正常 (<39.5°C) + 电量 > 30% → 允许连续批量高速消化历史积压；
 * - 普通状态 → 每次最多处理一批（6 条）；
 * - 高温 / 低电量 / 省电模式 → 仅处理实时支付通知（5 分钟内），历史积压延后至充电或降温；
 * - 实时支付通知永远最高优先级，自动插队到历史积压之前。
 */
object DevicePowerPolicy {
    const val LOW_BATTERY_PERCENT = 20
    const val CHARGING_TURBO_MIN_PERCENT = 30
    const val HIGH_TEMP_CELSIUS = 39.5
    const val CRITICAL_TEMP_CELSIUS = 43.0
    const val THERMAL_MODERATE_LEVEL = 2 // PowerManager.THERMAL_STATUS_MODERATE
    const val THERMAL_SEVERE_LEVEL = 3   // PowerManager.THERMAL_STATUS_SEVERE
    const val REALTIME_WINDOW_MS = 5 * 60 * 1000L
    const val NORMAL_BATCH_SIZE = 6
    const val TURBO_BATCH_SIZE = 12
    const val CONSERVE_BATCH_SIZE = 3

    fun readSnapshot(context: Context): DevicePowerSnapshot {
        val batteryIntent = runCatching {
            context.applicationContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val percent = if (level >= 0 && scale > 0) ((level * 100) / scale).coerceIn(0, 100) else 80

        val rawTempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 310) ?: 310
        val tempC = if (rawTempTenths in 1..900) rawTempTenths / 10.0 else 31.0

        val powerManager = runCatching {
            context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        }.getOrNull()
        val powerSave = powerManager?.isPowerSaveMode ?: false
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { powerManager?.currentThermalStatus ?: 0 }.getOrDefault(0)
        } else {
            0
        }

        return DevicePowerSnapshot(
            isCharging = isCharging,
            batteryPercent = percent,
            batteryTempCelsius = tempC,
            thermalStatus = thermal,
            isPowerSaveMode = powerSave,
        )
    }

    fun evaluate(snapshot: DevicePowerSnapshot, manualInteractive: Boolean = false): DrainExecutionPlan {
        if (manualInteractive) {
            return DrainExecutionPlan(
                mode = if (snapshot.isCharging && !snapshot.isOverheated) PowerThrottleMode.TURBO_CHARGING else PowerThrottleMode.NORMAL,
                maxItemsPerCycle = if (snapshot.isOverheated) NORMAL_BATCH_SIZE else TURBO_BATCH_SIZE,
                allowContinuousLoop = false,
                realtimeOnly = false,
                allowAmbiguousLlmRescue = !snapshot.isCriticallyOverheated,
                preferFastPathWithoutLlm = snapshot.isCriticallyOverheated,
                reason = "用户主动触发同步",
            )
        }

        if (snapshot.isOverheated || (snapshot.isLowBattery && !snapshot.isCharging) || (snapshot.isPowerSaveMode && !snapshot.isCharging)) {
            val why = when {
                snapshot.isCriticallyOverheated -> "设备温度偏高(${String.format(Locale.US, "%.1f", snapshot.batteryTempCelsius)}°C)，启用免模型快路径仅处理实时通知"
                snapshot.isOverheated -> "设备升温(${String.format(Locale.US, "%.1f", snapshot.batteryTempCelsius)}°C)，仅处理实时支付通知，历史积压延后"
                snapshot.isLowBattery -> "低电量(${snapshot.batteryPercent}%)，仅处理实时支付通知，历史积压延后"
                else -> "系统省电模式开启，仅处理实时支付通知，历史积压延后"
            }
            return DrainExecutionPlan(
                mode = PowerThrottleMode.CONSERVE_REALTIME_ONLY,
                maxItemsPerCycle = CONSERVE_BATCH_SIZE,
                allowContinuousLoop = false,
                realtimeOnly = true,
                allowAmbiguousLlmRescue = false,
                preferFastPathWithoutLlm = snapshot.isCriticallyOverheated,
                reason = why,
            )
        }

        if (snapshot.isCharging && snapshot.batteryPercent > CHARGING_TURBO_MIN_PERCENT && !snapshot.isPowerSaveMode) {
            return DrainExecutionPlan(
                mode = PowerThrottleMode.TURBO_CHARGING,
                maxItemsPerCycle = TURBO_BATCH_SIZE,
                allowContinuousLoop = true,
                realtimeOnly = false,
                allowAmbiguousLlmRescue = true,
                preferFastPathWithoutLlm = false,
                reason = "充电中(${snapshot.batteryPercent}% · ${String.format(Locale.US, "%.1f", snapshot.batteryTempCelsius)}°C)，允许批量高速清空历史积压",
            )
        }

        return DrainExecutionPlan(
            mode = PowerThrottleMode.NORMAL,
            maxItemsPerCycle = NORMAL_BATCH_SIZE,
            allowContinuousLoop = false,
            realtimeOnly = false,
            allowAmbiguousLlmRescue = true,
            preferFastPathWithoutLlm = false,
            reason = "普通状态，单次最多消化 $NORMAL_BATCH_SIZE 条（实时通知优先）",
        )
    }

    fun currentPlan(context: Context, manualInteractive: Boolean = false): DrainExecutionPlan =
        evaluate(readSnapshot(context), manualInteractive = manualInteractive)

    /**
     * 按“实时支付通知永远插队优先 + 温控/低电模式延后历史积压”选取本轮待消化队列。
     */
    fun selectPrioritizedBatch(
        allPending: List<LedgerCapture>,
        stagedById: Map<String, BrainDecision>,
        plan: DrainExecutionPlan,
        maxItemsOverride: Int? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<LedgerCapture> {
        val eligible = allPending.filter { cap ->
            val staged = stagedById[cap.id]
            staged == null ||
                cap.rawBody.length > staged.capture.rawBody.length ||
                (cap.itemName.isNotBlank() && staged.capture.itemName.isBlank()) ||
                cap.relatedSources.size > staged.capture.relatedSources.size
        }
        if (eligible.isEmpty()) return emptyList()

        val (realtime, historical) = eligible.partition { cap ->
            cap.postedAtMillis > 0L && abs(nowMillis - cap.postedAtMillis) <= REALTIME_WINDOW_MS
        }
        val sortedRealtime = realtime.sortedByDescending { it.postedAtMillis }
        val sortedHistorical = if (plan.realtimeOnly) {
            emptyList()
        } else {
            historical.sortedByDescending { it.postedAtMillis }
        }

        val limit = (maxItemsOverride ?: plan.maxItemsPerCycle).coerceAtLeast(1)
        return (sortedRealtime + sortedHistorical).take(limit)
    }
}
