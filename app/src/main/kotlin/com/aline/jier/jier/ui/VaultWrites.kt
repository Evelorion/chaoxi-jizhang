package com.aline.jier.jier.ui

import com.aline.jier.jier.ai.AiNotificationBrain
import com.aline.jier.jier.ai.BrainDecision
import com.aline.jier.jier.model.LedgerBook
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

internal class VaultWrites {
    val lock = Mutex()
    private val versionCounter = AtomicLong(0L)
    private var persistedVersion: Long = 0L

    fun nextVersion(): Long = versionCounter.incrementAndGet()

    suspend fun persist(save: suspend () -> Unit, acknowledge: () -> Unit = {}) {
        lock.withLock {
            save()
            acknowledge()
        }
    }

    /**
     * 严格按版本号单调落盘：若后续更新的快照版本已先行写入磁盘，则跳过旧快照覆盖，
     * 防止快速连续记账/编辑时因协程调度乱序导致旧账本覆盖新账本。
     */
    suspend fun persistVersion(
        version: Long,
        save: suspend () -> Unit,
        acknowledge: () -> Unit = {},
    ): Boolean = lock.withLock {
        if (version < persistedVersion) {
            acknowledge()
            return@withLock false
        }
        save()
        persistedVersion = version
        acknowledge()
        true
    }
}

internal fun isCurrentSnapshot(base: LedgerBook, current: LedgerBook) = base === current

internal fun applyStaged(current: LedgerBook, staged: List<BrainDecision>): LedgerBook =
    staged.fold(current) { book, decision -> AiNotificationBrain.commitDecisionToBook(book, decision) }
