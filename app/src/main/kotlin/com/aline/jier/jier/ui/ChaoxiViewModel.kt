package com.aline.jier.jier.ui

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.view.WindowManager
import java.io.File
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aline.jier.jier.AppVisibility
import com.aline.jier.jier.CaptureDrainService
import com.aline.jier.jier.LedgerCapture
import com.aline.jier.jier.NotificationSourcePolicy
import com.aline.jier.jier.RawNotification
import com.aline.jier.jier.ai.AiBrainStore
import com.aline.jier.jier.ai.AiNotificationBrain
import com.aline.jier.jier.ai.BrainTelemetry
import com.aline.jier.jier.ai.LedgerQueryEngine
import com.aline.jier.jier.ai.LocalAiEngine
import com.aline.jier.jier.ai.LocalAiModel
import com.aline.jier.jier.ai.ModelDownloadStatus
import com.aline.jier.jier.ai.PendingChatAction
import com.aline.jier.jier.ai.SelfCheckReport
import com.aline.jier.jier.ai.SmartPromptSuggestion
import com.aline.jier.jier.ai.TransactionDraft
import com.aline.jier.jier.ai.isGroundedNumericReply
import com.aline.jier.jier.data.CloudSyncEngine
import com.aline.jier.jier.data.VaultStorage
import com.aline.jier.jier.engine.AutoCaptureBridge
import com.aline.jier.jier.engine.ClassificationEngine
import com.aline.jier.jier.engine.ExchangeRateService
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.engine.LocationEngine
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.AppI18n
import com.aline.jier.jier.model.AssetAccount
import com.aline.jier.jier.model.BudgetEnvelope
import com.aline.jier.jier.model.CategorizationRule
import com.aline.jier.jier.model.ChatLink
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.CustomCategory
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.FavoriteLocation
import com.aline.jier.jier.model.LedgerAiMessage
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.LedgerPeriod
import com.aline.jier.jier.model.LocationTrackingMode
import com.aline.jier.jier.model.NEEDS_REVIEW_TAG
import com.aline.jier.jier.model.PaymentChannel
import com.aline.jier.jier.model.RecurringPlan
import com.aline.jier.jier.model.SavingsGoal
import com.aline.jier.jier.model.ThemeModeOption
import com.aline.jier.jier.model.ThemePaletteOption
import com.aline.jier.jier.model.VaultSettings
import com.aline.jier.jier.ui.components.ChaoxiTab
import kotlinx.coroutines.Job
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

sealed interface VaultAuthState {
    data object NeedsSetup : VaultAuthState
    data object Locked : VaultAuthState
    data object Unlocked : VaultAuthState
}

data class BannerMessage(
    val text: String,
    val isError: Boolean = false,
)

data class ChaoxiUiState(
    val authState: VaultAuthState = VaultAuthState.NeedsSetup,
    val book: LedgerBook = LedgerBook(),
    val activeTab: ChaoxiTab = ChaoxiTab.Home,
    val banner: BannerMessage? = null,
    val notificationAccessEnabled: Boolean = false,
    val captureStats: Map<String, Int> = emptyMap(),
    val rawNotifications: List<RawNotification> = emptyList(),
    val notificationSources: List<NotificationSourcePolicy.SeenSource> = emptyList(),
    val downloadStatuses: Map<String, ModelDownloadStatus> = emptyMap(),
    val selfCheckReport: SelfCheckReport? = null,
    val isCheckingAi: Boolean = false,
    val aiQueryLoading: Boolean = false,
    val aiPendingAction: PendingChatAction? = null,
    val aiSuggestions: List<SmartPromptSuggestion> = emptyList(),
    val anomalyExplanations: Map<String, String> = emptyMap(),
    val highlightedEntryIds: Set<String> = emptySet(),
    val biometricAvailable: Boolean = false,
    val biometricSaved: Boolean = false,
    val isSyncingCapture: Boolean = false,
    val isRefreshingRates: Boolean = false,
    val isCloudSyncing: Boolean = false,
    val cloudSyncToken: String = "",
    val cloudPassphrase: String = "",
    val cloudSessionToken: String = "",
    val cloudUsername: String = "",
    val cloudDisplayName: String = "",
    val cloudRole: String = "",
    val cloudHasKeyBundle: Boolean = false,
    val cloudInitialized: Boolean? = null,
    val cloudAllowRegistration: Boolean = true,
    val cloudVaultList: List<String> = emptyList(),
    val cloudPending2faTicket: String? = null,
    val cloudNewRecoveryKey: String? = null,
    val cloudStatusText: String = "",
    val brainTelemetry: BrainTelemetry = BrainTelemetry(),
    val stagedBrainCount: Int = 0,
)

class ChaoxiViewModel(application: Application) : AndroidViewModel(application) {
    val storage = VaultStorage(application)
    val cloudSync = CloudSyncEngine()
    val autoCapture = AutoCaptureBridge(application)
    val aiEngine = LocalAiEngine(application)
    val queryEngine = LedgerQueryEngine(aiEngine)
    val locationEngine = LocationEngine(application)

    private var sessionPassphrase: String? = null
    private var pendingCloud2faPassword: String = ""
    private var bannerJob: Job? = null
    private var lockGraceJob: Job? = null
    private var capturePollingJob: Job? = null
    private var downloadPollJob: Job? = null
    private var cloudAutoSyncJob: Job? = null

    private val _uiState = MutableStateFlow(
        ChaoxiUiState(
            authState = if (storage.hasVault()) VaultAuthState.Locked else VaultAuthState.NeedsSetup,
            biometricAvailable = storage.isBiometricAvailable(),
            biometricSaved = storage.hasSavedBiometricPassphrase(),
            cloudSyncToken = storage.getCloudSyncToken(),
            cloudPassphrase = storage.getCloudPassphrase(),
            cloudSessionToken = storage.getCloudSessionToken(),
            cloudUsername = storage.getCloudUsername(),
            cloudDisplayName = storage.getCloudDisplayName(),
            cloudRole = storage.getCloudRole(),
            cloudHasKeyBundle = storage.getCloudHasKeyBundle(),
        )
    )
    val uiState: StateFlow<ChaoxiUiState> = _uiState.asStateFlow()

    private val brainBroadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (_uiState.value.authState == VaultAuthState.Unlocked) {
                syncAutoCaptureNow(silent = true)
            } else {
                refreshSystemStatus()
            }
        }
    }

    init {
        ContextCompat.registerReceiver(
            getApplication(),
            brainBroadcastReceiver,
            IntentFilter(CaptureDrainService.ACTION_BRAIN_DIGESTED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        refreshSystemStatus()
        aiEngine.warmUpBestInstalledModel()
        startCapturePoller()
    }

    override fun onCleared() {
        super.onCleared()
        runCatching { getApplication<Application>().unregisterReceiver(brainBroadcastReceiver) }
        aiEngine.release()
    }

    fun selectTab(tab: ChaoxiTab) {
        _uiState.update { it.copy(activeTab = tab, highlightedEntryIds = emptySet()) }
        if (tab == ChaoxiTab.AskAi && _uiState.value.authState == VaultAuthState.Unlocked) {
            aiEngine.warmUp(_uiState.value.book.settings)
        }
    }

    fun clearHighlightedEntries() {
        _uiState.update { it.copy(highlightedEntryIds = emptySet()) }
    }

    fun openHighlightedEntries(ids: List<String>) {
        _uiState.update {
            it.copy(
                activeTab = ChaoxiTab.Transactions,
                highlightedEntryIds = ids.toSet(),
            )
        }
    }

    fun showBanner(text: String, isError: Boolean = false) {
        bannerJob?.cancel()
        _uiState.update { it.copy(banner = BannerMessage(text, isError)) }
        bannerJob = viewModelScope.launch {
            delay(if (isError) 6000L else 3500L)
            _uiState.update { it.copy(banner = null) }
        }
    }

    fun dismissBanner() {
        bannerJob?.cancel()
        _uiState.update { it.copy(banner = null) }
    }

    // ── Vault Auth & Lifecycle ─────────────────────────────────────────────

    fun createVault(passphrase: String, confidentialMode: Boolean, enableBiometric: Boolean) {
        if (passphrase.length < 6) {
            showBanner("口令至少需要 6 位字符", isError = true)
            return
        }
        viewModelScope.launch {
            runCatching {
                val book = storage.createVault(passphrase, confidentialMode)
                if (enableBiometric && storage.isBiometricAvailable()) {
                    storage.saveBiometricPassphrase(passphrase)
                }
                val finalBook = book.copy(
                    settings = book.settings.copy(
                        biometricUnlockEnabled = enableBiometric && storage.isBiometricAvailable()
                    )
                )
                storage.saveBook(finalBook, passphrase)
                finalBook
            }.onSuccess { book ->
                sessionPassphrase = passphrase
                AppCategories.syncCustomCategories(book.settings.customCategories)
                AppI18n.sync(book.settings.language)
                AiBrainStore.syncContextFromBook(getApplication(), book)
                _uiState.update {
                    it.copy(
                        authState = VaultAuthState.Unlocked,
                        book = book,
                        biometricSaved = storage.hasSavedBiometricPassphrase(),
                        aiSuggestions = queryEngine.buildSuggestions(book),
                    )
                }
                syncAutoCaptureNow(silent = true)
                aiEngine.warmUp(book.settings)
                refreshLiveExchangeRates(force = false, silent = true)
                triggerSilentCloudSyncIfConfigured()
            }.onFailure {
                showBanner("创建账本失败：${it.message}", isError = true)
            }
        }
    }

    fun unlockWithPassphrase(passphrase: String) {
        if (passphrase.isBlank()) {
            showBanner("请输入解锁口令", isError = true)
            return
        }
        viewModelScope.launch {
            runCatching { writes.lock.withLock { storage.unlockVault(passphrase) } }
                .onSuccess { book ->
                    sessionPassphrase = passphrase
                    AppCategories.syncCustomCategories(book.settings.customCategories)
                    AppI18n.sync(book.settings.language)
                    AiBrainStore.syncContextFromBook(getApplication(), book)
                    _uiState.update {
                        it.copy(
                            authState = VaultAuthState.Unlocked,
                            book = book,
                            aiSuggestions = queryEngine.buildSuggestions(book),
                        )
                    }
                    refreshModelStatuses()
                    aiEngine.warmUp(book.settings)
                    syncAutoCaptureNow(silent = true)
                    refreshLiveExchangeRates(force = false, silent = true)
                    triggerSilentCloudSyncIfConfigured()
                }
                .onFailure {
                    showBanner("口令错误或密文损坏，请重试", isError = true)
                }
        }
    }

    fun unlockWithBiometrics(activity: FragmentActivity) {
        val savedPass = storage.getSavedBiometricPassphrase()
        if (savedPass.isNullOrBlank()) {
            showBanner("尚未开启生物识别免密解锁", isError = true)
            return
        }
        viewModelScope.launch {
            val ok = storage.authenticateBiometric(activity)
            if (ok) unlockWithPassphrase(savedPass)
        }
    }

    fun lockVaultNow() {
        sessionGeneration++
        sessionPassphrase = null
        queryEngine.resetContext()
        _uiState.update {
            it.copy(
                authState = if (storage.hasVault()) VaultAuthState.Locked else VaultAuthState.NeedsSetup,
                aiPendingAction = null,
            )
        }
    }

    fun resetVaultCompletely() {
        viewModelScope.launch {
            writes.persist({ storage.resetVault() })
            sessionGeneration++
            sessionPassphrase = null
            queryEngine.resetContext()
            _uiState.update {
                ChaoxiUiState(
                    authState = VaultAuthState.NeedsSetup,
                    biometricAvailable = storage.isBiometricAvailable(),
                )
            }
            showBanner("已清空本地加密账本")
        }
    }

    fun onAppResumed(activity: FragmentActivity?) {
        AppVisibility.setForeground(getApplication(), true)
        lockGraceJob?.cancel()
        autoCapture.ensureListenerActiveAndSweep()
        refreshSystemStatus()
        activity?.let { applyScreenshotPrivacy(it) }
        if (_uiState.value.authState == VaultAuthState.Unlocked) {
            refreshModelStatuses()
            aiEngine.warmUp(_uiState.value.book.settings)
            syncAutoCaptureNow(silent = true)
            triggerSilentCloudSyncIfConfigured()
        }
    }

    fun onAppPaused() {
        AppVisibility.setForeground(getApplication(), false)
        val state = _uiState.value
        if (state.authState != VaultAuthState.Unlocked) return
        if (!state.book.settings.quickLockOnBackground) return

        lockGraceJob?.cancel()
        lockGraceJob = viewModelScope.launch {
            syncAutoCaptureNow(silent = true)
            val stats = autoCapture.stats()
            val pending = stats["pendingCount"] ?: 0
            if (pending > 0) {
                autoCapture.updateDrainService(pending)
                // Give background drain up to 10 minutes before locking
                var waited = 0
                while (waited < 600_000) {
                    delay(5_000L)
                    waited += 5_000
                    syncAutoCaptureNow(silent = true)
                    if ((autoCapture.stats()["pendingCount"] ?: 0) == 0) {
                        delay(5_000L)
                        break
                    }
                }
            } else {
                delay(30_000L)
            }
            if (!AppVisibility.isForeground(getApplication())) {
                lockVaultNow()
            }
        }
    }

    fun applyScreenshotPrivacy(activity: FragmentActivity) {
        val allow = _uiState.value.book.settings.allowScreenshots
        if (allow) {
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    // ── Book Mutation Helper ───────────────────────────────────────────────

    private val writes = VaultWrites()
    private var sessionGeneration = 0L

    private fun acceptCloudSnapshot(base: LedgerBook, result: LedgerBook): Boolean {
        if (!isCurrentSnapshot(base, _uiState.value.book)) {
            _uiState.update { it.copy(isCloudSyncing = false, cloudStatusText = "本地账本有更新，正在重新同步") }
            scheduleCloudAutoSync()
            return false
        }
        updateBook(triggerAutoSync = false) { result }
        return true
    }

    private fun updateBook(triggerAutoSync: Boolean = true, transform: (LedgerBook) -> LedgerBook) {
        val pass = sessionPassphrase ?: return
        val generation = sessionGeneration
        val updated = transform(_uiState.value.book)
        val version = writes.nextVersion()
        publishBook(updated)
        viewModelScope.launch {
            runCatching {
                writes.persistVersion(
                    version = version,
                    save = {
                        if (generation == sessionGeneration) {
                            storage.saveBook(updated, sessionPassphrase ?: pass)
                        }
                    },
                )
            }.onFailure { showBanner("保存失败：${it.message}", isError = true) }
        }
        if (triggerAutoSync) scheduleCloudAutoSync()
    }

    private fun publishBook(updated: LedgerBook) {
        AppCategories.syncCustomCategories(updated.settings.customCategories)
        AppI18n.sync(updated.settings.language)
        AiBrainStore.syncContextFromBook(getApplication(), updated)
        _uiState.update {
            it.copy(
                book = updated,
                aiSuggestions = queryEngine.buildSuggestions(updated),
            )
        }

    }

    private fun scheduleCloudAutoSync() {
        val state = _uiState.value
        val s = state.book.settings
        val bearer = state.cloudSessionToken.ifBlank { state.cloudSyncToken }
        val pass = state.cloudPassphrase.ifBlank { sessionPassphrase.orEmpty() }
        if (s.cloudServerUrl.isBlank() || s.cloudVaultId.isBlank() || bearer.length < 4 || pass.length < 4) return
        if (state.authState != VaultAuthState.Unlocked) return

        cloudAutoSyncJob?.cancel()
        cloudAutoSyncJob = viewModelScope.launch {
            delay(1_500L)
            runAutoCloudSync(
                serverUrl = s.cloudServerUrl,
                vaultId = s.cloudVaultId,
                bearer = bearer,
                passphrase = pass,
                announce = false,
            )
        }
    }

    private fun triggerSilentCloudSyncIfConfigured() {
        val state = _uiState.value
        val s = state.book.settings
        val bearer = state.cloudSessionToken.ifBlank { state.cloudSyncToken }
        val pass = state.cloudPassphrase.ifBlank { sessionPassphrase.orEmpty() }
        if (s.cloudServerUrl.isBlank() || s.cloudVaultId.isBlank() || bearer.length < 4 || pass.length < 4) return
        if (state.isCloudSyncing) return
        viewModelScope.launch {
            runAutoCloudSync(
                serverUrl = s.cloudServerUrl,
                vaultId = s.cloudVaultId,
                bearer = bearer,
                passphrase = pass,
                announce = false,
            )
        }
    }

    private suspend fun runAutoCloudSync(
        serverUrl: String,
        vaultId: String,
        bearer: String,
        passphrase: String,
        announce: Boolean,
    ) {
        if (serverUrl.isBlank() || vaultId.length < 3 || bearer.length < 4 || passphrase.length < 4) return
        _uiState.update { it.copy(isCloudSyncing = true, cloudStatusText = "正在自动同步本地账本至云端…") }
        val syncBase = _uiState.value.book
        cloudSync.pushOrMerge(
            serverUrl = serverUrl,
            vaultId = vaultId,
            syncToken = bearer,
            passphrase = passphrase,
            localBook = syncBase,
        ).onSuccess { outcome ->
            if (!acceptCloudSnapshot(syncBase, outcome.mergedBook)) return@onSuccess
            _uiState.update {
                it.copy(
                    isCloudSyncing = false,
                    cloudVaultList = if (vaultId in it.cloudVaultList) it.cloudVaultList else (listOf(vaultId) + it.cloudVaultList),
                    cloudStatusText = if (outcome.mergedWithRemote) {
                        "已自动双向合并同步至云端 v${outcome.remoteVersion}（共 ${outcome.mergedBook.entries.size} 笔）"
                    } else {
                        "已自动加密上传至云端 v${outcome.remoteVersion}（共 ${outcome.mergedBook.entries.size} 笔）"
                    },
                )
            }
            if (announce) {
                showBanner("已自动同步全部账本数据至云端（v${outcome.remoteVersion}）")
            }
        }.onFailure { err ->
            _uiState.update {
                it.copy(isCloudSyncing = false, cloudStatusText = "自动同步未完成：${err.message}")
            }
            if (announce) {
                showBanner("自动同步未完成：${err.message}", isError = true)
            }
        }
    }

    fun updateSettings(transform: (VaultSettings) -> VaultSettings) {
        updateBook { it.copy(settings = transform(it.settings)) }
    }

    fun toggleMaskAmounts() {
        updateSettings { it.copy(maskAmounts = !it.maskAmounts) }
    }

    fun toggleBiometricUnlock(enable: Boolean) {
        val pass = sessionPassphrase ?: return
        if (enable && storage.isBiometricAvailable()) {
            storage.saveBiometricPassphrase(pass)
        } else {
            storage.clearBiometricPassphrase()
        }
        updateSettings { it.copy(biometricUnlockEnabled = enable && storage.isBiometricAvailable()) }
        _uiState.update { it.copy(biometricSaved = storage.hasSavedBiometricPassphrase()) }
    }

    fun changeVaultPassphrase(oldPass: String, newPass: String) {
        if (oldPass != sessionPassphrase) {
            showBanner("原口令不正确", isError = true)
            return
        }
        if (newPass.length < 6) {
            showBanner("新口令至少需要 6 位", isError = true)
            return
        }
        viewModelScope.launch {
            runCatching {
                writes.lock.withLock {
                    storage.saveBook(_uiState.value.book, newPass)
                    sessionPassphrase = newPass
                }
                if (_uiState.value.book.settings.biometricUnlockEnabled) {
                    storage.saveBiometricPassphrase(newPass)
                }
            }.onSuccess {
                showBanner("已更新加密口令")
            }.onFailure {
                showBanner("修改口令失败：${it.message}", isError = true)
            }
        }
    }

    // ── Entries CRUD & Location Backfill ──────────────────────────────────

    fun upsertEntry(entry: LedgerEntry) {
        val isNew = _uiState.value.book.entries.none { it.id == entry.id }
        updateBook { book ->
            val list = book.entries.toMutableList()
            val idx = list.indexOfFirst { it.id == entry.id }
            val cleaned = if (idx >= 0) {
                val old = list[idx]
                val manualOverrides = old.manualOverrideFields.toMutableSet()
                if (old.categoryId != entry.categoryId) manualOverrides += "categoryId"
                if (old.merchant != entry.merchant) manualOverrides += "merchant"
                if (old.title != entry.title) manualOverrides += "title"
                val next = entry.copy(
                    tags = entry.tags.filterNot { it == NEEDS_REVIEW_TAG },
                    manualOverrideFields = manualOverrides.toList(),
                )
                list[idx] = next
                if (old.categoryId != next.categoryId || old.merchant != next.merchant) {
                    AiBrainStore.recordUserCorrection(getApplication(), next, next.categoryId)
                }
                ClassificationEngine.learnFromUserCategoryEdit(
                    book = book.copy(entries = list),
                    entry = next,
                    newCategoryId = next.categoryId,
                    previousCategoryId = old.categoryId,
                )
            } else {
                list.add(0, entry)
                book.copy(entries = list)
            }
            cleaned.copy(entries = ClassificationEngine.linkRefundBindings(cleaned.entries))
        }
        if (isNew && _uiState.value.book.settings.autoRecordLocation && entry.locationInfo.isBlank()) {
            backfillEntryLocation(entry.id)
        }
    }

    fun deleteEntry(entryId: String) {
        updateBook { book ->
            val remaining = book.entries.filterNot { it.id == entryId }
            book.copy(entries = ClassificationEngine.linkRefundBindings(remaining))
        }
    }

    private fun backfillEntryLocation(entryId: String) {
        viewModelScope.launch {
            val book = _uiState.value.book
            val resolved = locationEngine.resolveCurrentLocation(book.settings.locationMode, book.favoriteLocations)
                ?: return@launch
            updateBook { current ->
                current.copy(
                    entries = current.entries.map { e ->
                        if (e.id == entryId && e.locationInfo.isBlank()) {
                            e.copy(
                                locationInfo = resolved.label,
                                latitude = resolved.latitude,
                                longitude = resolved.longitude,
                            )
                        } else e
                    }
                )
            }
        }
    }

    // ── Budgets, Goals, Subscriptions, Periods, Accounts, Rules, Locations ─

    fun upsertBudget(budget: BudgetEnvelope) {
        updateBook { book ->
            val list = book.budgets.toMutableList()
            val idx = list.indexOfFirst { it.id == budget.id }
            if (idx >= 0) list[idx] = budget else list.add(budget)
            book.copy(budgets = list)
        }
    }

    fun deleteBudget(id: String) {
        updateBook { it.copy(budgets = it.budgets.filterNot { b -> b.id == id }) }
    }

    fun upsertGoal(goal: SavingsGoal) {
        updateBook { book ->
            val list = book.goals.toMutableList()
            val idx = list.indexOfFirst { it.id == goal.id }
            if (idx >= 0) list[idx] = goal else list.add(goal)
            book.copy(goals = list)
        }
    }

    fun addToGoal(goalId: String, delta: Double) {
        updateBook { book ->
            book.copy(
                goals = book.goals.map { g ->
                    if (g.id == goalId) g.copy(currentAmount = (g.currentAmount + delta).coerceAtLeast(0.0)) else g
                }
            )
        }
    }

    fun deleteGoal(id: String) {
        updateBook { it.copy(goals = it.goals.filterNot { g -> g.id == id }) }
    }

    fun upsertSubscription(plan: RecurringPlan) {
        updateBook { book ->
            val list = book.subscriptions.toMutableList()
            val idx = list.indexOfFirst { it.id == plan.id }
            if (idx >= 0) list[idx] = plan else list.add(plan)
            book.copy(subscriptions = list)
        }
    }

    fun deleteSubscription(id: String) {
        updateBook { it.copy(subscriptions = it.subscriptions.filterNot { p -> p.id == id }) }
    }

    fun upsertPeriod(period: LedgerPeriod): Boolean {
        val others = _uiState.value.book.periods.filterNot { it.id == period.id }
        if (others.any { LedgerStatsEngine.periodsOverlap(it, period) }) {
            showBanner("账期时间范围与现有账期重叠，请调整", isError = true)
            return false
        }
        updateBook { book ->
            val list = book.periods.toMutableList()
            val idx = list.indexOfFirst { it.id == period.id }
            if (idx >= 0) list[idx] = period else list.add(period)
            book.copy(periods = list)
        }
        return true
    }

    fun deletePeriod(id: String) {
        updateBook { it.copy(periods = it.periods.filterNot { p -> p.id == id }) }
    }

    fun upsertAssetAccount(account: AssetAccount) {
        updateBook { book ->
            val list = book.assetAccounts.toMutableList()
            val idx = list.indexOfFirst { it.id == account.id }
            if (idx >= 0) list[idx] = account else list.add(account)
            book.copy(assetAccounts = list)
        }
    }

    fun deleteAssetAccount(id: String) {
        updateBook { it.copy(assetAccounts = it.assetAccounts.filterNot { a -> a.id == id }) }
    }

    fun upsertRule(rule: CategorizationRule) {
        updateBook { book ->
            val list = book.customRules.toMutableList()
            val idx = list.indexOfFirst { it.id == rule.id }
            if (idx >= 0) list[idx] = rule else list.add(0, rule)
            book.copy(customRules = list)
        }
    }

    fun deleteRule(id: String) {
        updateBook { it.copy(customRules = it.customRules.filterNot { r -> r.id == id }) }
    }

    fun upsertFavoriteLocation(loc: FavoriteLocation) {
        updateBook { book ->
            val list = book.favoriteLocations.toMutableList()
            val idx = list.indexOfFirst { it.id == loc.id }
            if (idx >= 0) list[idx] = loc else list.add(loc)
            book.copy(favoriteLocations = list)
        }
    }

    fun deleteFavoriteLocation(id: String) {
        updateBook { it.copy(favoriteLocations = it.favoriteLocations.filterNot { l -> l.id == id }) }
    }

    fun setCurrencyRate(code: String, rateToCny: Double?) {
        updateSettings { s ->
            val map = s.currencyRates.toMutableMap()
            if (rateToCny == null || rateToCny <= 0) map.remove(code) else map[code] = rateToCny
            s.copy(currencyRates = map)
        }
    }

    fun refreshLiveExchangeRates(force: Boolean = true, silent: Boolean = false) {
        val settings = _uiState.value.book.settings
        if (!force && !settings.autoUpdateExchangeRates) return
        val ageMs = System.currentTimeMillis() - settings.autoRatesUpdatedAtMillis
        val sixHoursMs = 6L * 3600L * 1000L
        if (!force && settings.autoCurrencyRates.isNotEmpty() && ageMs in 0..sixHoursMs) return
        if (_uiState.value.isRefreshingRates) return

        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingRates = true) }
            try {
                ExchangeRateService.fetchLiveRates()
                    .onSuccess { res ->
                        updateSettings { s ->
                            s.copy(
                                autoCurrencyRates = res.ratesToCny,
                                autoRatesUpdatedAtMillis = res.fetchedAtMillis,
                                autoRatesProvider = res.providerLabel,
                            )
                        }
                        if (!silent) {
                            showBanner("已联网同步 ${res.ratesToCny.size} 种实时汇率（${res.providerLabel}）")
                        }
                    }
                    .onFailure { err ->
                        if (!silent) {
                            showBanner("实时汇率同步失败：${err.message ?: "请检查网络"}", isError = true)
                        }
                    }
            } finally {
                _uiState.update { it.copy(isRefreshingRates = false) }
            }
        }
    }

    fun upsertCustomCategory(category: CustomCategory) {
        val cleanName = category.name.trim()
        if (cleanName.isBlank()) return
        val normalized = category.copy(
            name = cleanName,
            emoji = category.emoji.trim().ifBlank { "🏷️" },
        )
        updateSettings { s ->
            val list = s.customCategories.toMutableList()
            val idx = list.indexOfFirst { it.id == normalized.id }
            if (idx >= 0) list[idx] = normalized else list.add(normalized)
            s.copy(customCategories = list)
        }
        showBanner("已保存自定义分类「${normalized.emoji} ${normalized.name}」")
    }

    fun deleteCustomCategory(categoryId: String) {
        val fallback = _uiState.value.book.settings.defaultExpenseCategoryId.ifBlank { "daily" }
        updateBook { book ->
            val removed = book.settings.customCategories.firstOrNull { it.id == categoryId }
            val nextCustom = book.settings.customCategories.filterNot { it.id == categoryId }
            val nextEntries = if (removed != null) {
                val safeFallback = if (removed.type == EntryType.income) "salary" else fallback
                book.entries.map { e -> if (e.categoryId == categoryId) e.copy(categoryId = safeFallback) else e }
            } else book.entries
            book.copy(
                entries = nextEntries,
                settings = book.settings.copy(customCategories = nextCustom),
            )
        }
        showBanner("已删除自定义分类，关联流水已归入默认分类")
    }

    // ── Auto-Capture Sync & Raw Notifications ──────────────────────────────

    private fun startCapturePoller() {
        capturePollingJob?.cancel()
        capturePollingJob = viewModelScope.launch {
            while (true) {
                delay(20_000L)
                if (_uiState.value.authState == VaultAuthState.Unlocked) {
                    syncAutoCaptureNow(silent = true)
                }
            }
        }
    }

    fun refreshSystemStatus() {
        val app = getApplication<Application>()
        val staged = AiBrainStore.peekStagedDecisions(app)
        _uiState.update {
            it.copy(
                notificationAccessEnabled = autoCapture.isNotificationAccessEnabled(),
                captureStats = autoCapture.stats(),
                rawNotifications = autoCapture.fetchRawNotifications(100),
                notificationSources = autoCapture.listSources(),
                biometricAvailable = storage.isBiometricAvailable(),
                biometricSaved = storage.hasSavedBiometricPassphrase(),
                brainTelemetry = AiBrainStore.loadTelemetry(app),
                stagedBrainCount = staged.size,
            )
        }
    }

    fun syncAutoCaptureNow(silent: Boolean = false) {
        if (_uiState.value.authState != VaultAuthState.Unlocked) return
        if (_uiState.value.isSyncingCapture) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingCapture = true) }
            try {
                val app = getApplication<Application>()
                val generation = sessionGeneration
                val initial = _uiState.value.book
                if (!initial.settings.autoCaptureEnabled) return@launch

                autoCapture.ensureListenerActiveAndSweep()
                AiBrainStore.syncContextFromBook(app, initial)

                // 1. 先运行本地 AI 大脑消化队列中尚未消化的通知（全部通知必须经由大脑；用户手动点击时不受后台温控延后限制）
                AiNotificationBrain.digestPendingQueue(
                    context = app,
                    aiEngine = aiEngine,
                    manualInteractive = !silent,
                )

                // 2. 取出大脑暂存决策（包括应用锁屏期间在后台由大脑先行处理好的通知）
                if (generation != sessionGeneration) return@launch
                val pass = sessionPassphrase ?: return@launch
                val current = _uiState.value.book
                if (!current.settings.autoCaptureEnabled) return@launch
                val staged = AiBrainStore.peekStagedDecisions(app)
                if (staged.isNotEmpty()) {
                    // No suspension between reading the current book and publishing the merged state.
                    val updated = applyStaged(current, staged)
                    val version = writes.nextVersion()
                    publishBook(updated)
                    writes.persistVersion(
                        version = version,
                        save = {
                            check(generation == sessionGeneration) { "账本已锁定，稍后重试落盘" }
                            storage.saveBook(updated, sessionPassphrase ?: pass)
                        },
                        acknowledge = { AiBrainStore.acknowledgeStagedDecisions(app, staged) },
                    )
                    if (generation != sessionGeneration) return@launch
                    scheduleCloudAutoSync()
                    if (!silent) showBanner("已保存 ${staged.size} 条通知处理结果，新增 ${updated.entries.size - current.entries.size} 笔流水")
                } else if (!silent) {
                    showBanner("暂无待入账的支付通知")
                }
                val left = autoCapture.stats()["pendingCount"] ?: 0
                if (left > 0) autoCapture.updateDrainService(left) else autoCapture.updateDrainService(0)
                refreshSystemStatus()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                showBanner("自动入账未完成，将重试：${e.message}", isError = true)
            } finally {
                _uiState.update { it.copy(isSyncingCapture = false) }
            }
        }
    }

    fun rescueRawNotificationWithBrain(raw: RawNotification) {
        viewModelScope.launch {
            val book = _uiState.value.book
            val rescued = AiNotificationBrain.rescueRawNotification(raw, aiEngine, book.settings)
            if (rescued == null) {
                showBanner("本地Gemma模型未就绪或判定非真实交易，可手动补记", isError = true)
                return@launch
            }
            val src = com.aline.jier.jier.SourceRegistry.lookup(raw.packageName)?.source ?: "otherPay"
            val entry = LedgerEntry(
                title = rescued.title,
                merchant = rescued.merchant,
                counterpartyName = if (rescued.entryType == EntryType.transfer) rescued.merchant else "",
                note = buildString {
                    if (rescued.isRefund) append("退款 · ")
                    append(raw.body.take(120))
                },
                amount = rescued.amount,
                currency = rescued.currency,
                type = rescued.entryType,
                categoryId = rescued.categoryId,
                channel = ClassificationEngine.mapChannel(src),
                occurredAt = Instant.ofEpochMilli(raw.postedAtMillis.takeIf { it > 0 } ?: System.currentTimeMillis()).toString(),
                tags = listOf(raw.sourceLabel, com.aline.jier.jier.model.AI_TAG),
                autoCaptured = true,
                sourceLabel = raw.sourceLabel,
            )
            upsertEntry(entry)
            autoCapture.markRawStatus(raw.id, "parsed", "AI 大脑已识别入账")
            refreshSystemStatus()
            showBanner("AI 大脑已识别：${rescued.title} · ${Currencies.of(rescued.currency).format(rescued.amount)}")
        }
    }

    fun toggleNotificationSource(packageName: String, enabled: Boolean) {
        val updated = autoCapture.setSourceEnabled(packageName, enabled)
        _uiState.update { it.copy(notificationSources = updated) }
    }

    fun clearRawNotifications() {
        autoCapture.clearRawNotifications()
        refreshSystemStatus()
    }

    fun backfillRawNotification(raw: RawNotification, amount: Double, type: EntryType, categoryId: String) {
        val src = com.aline.jier.jier.SourceRegistry.lookup(raw.packageName)?.source ?: "otherPay"
        val entry = LedgerEntry(
            title = raw.title.ifBlank { raw.sourceLabel },
            merchant = raw.title.ifBlank { raw.sourceLabel },
            note = raw.body.take(120),
            amount = amount,
            currency = "CNY",
            type = type,
            categoryId = categoryId,
            channel = ClassificationEngine.mapChannel(src),
            occurredAt = Instant.ofEpochMilli(raw.postedAtMillis.takeIf { it > 0 } ?: System.currentTimeMillis()).toString(),
            autoCaptured = true,
            sourceLabel = raw.sourceLabel,
        )
        upsertEntry(entry)
        autoCapture.markRawStatus(raw.id, "parsed", "已手动补记")
        refreshSystemStatus()
        showBanner("已补记并标记为已处理")
    }

    // ── Local Gemma 4 Model Management ──────────────────────────────────────

    fun refreshModelStatuses() {
        viewModelScope.launch {
            val map = mutableMapOf<String, ModelDownloadStatus>()
            var anyActive = false
            for (model in LocalAiModel.available) {
                val st = aiEngine.queryAndVerifyDownload(model)
                map[model.id] = st
                if (st.isActive) anyActive = true
            }
            _uiState.update { it.copy(downloadStatuses = map) }
            if (anyActive && downloadPollJob?.isActive != true) {
                startDownloadPolling()
            }
        }
    }

    private fun startDownloadPolling() {
        downloadPollJob?.cancel()
        downloadPollJob = viewModelScope.launch {
            while (true) {
                delay(1500L)
                val map = mutableMapOf<String, ModelDownloadStatus>()
                var anyActive = false
                for (model in LocalAiModel.available) {
                    val st = aiEngine.queryAndVerifyDownload(model)
                    map[model.id] = st
                    if (st.isActive) anyActive = true
                }
                _uiState.update { it.copy(downloadStatuses = map) }
                if (!anyActive) break
            }
        }
    }

    fun startModelDownload(model: LocalAiModel) {
        val useMirror = _uiState.value.book.settings.useMirrorForModelDownload
        runCatching { aiEngine.startDownload(model, useMirror) }
            .onSuccess {
                refreshModelStatuses()
                startDownloadPolling()
                showBanner("已开始后台下载 ${model.name}")
            }
            .onFailure {
                showBanner("启动下载失败：${it.message}", isError = true)
            }
    }

    fun cancelModelDownload(model: LocalAiModel) {
        aiEngine.cancelDownload(model)
        refreshModelStatuses()
    }

    fun deleteModel(model: LocalAiModel) {
        aiEngine.deleteModel(model)
        refreshModelStatuses()
        showBanner("已清理 ${model.name} 模型文件")
    }

    fun runAiSelfCheck() {
        viewModelScope.launch {
            _uiState.update { it.copy(isCheckingAi = true) }
            val report = aiEngine.runSelfTest(_uiState.value.book.settings)
            _uiState.update { it.copy(selfCheckReport = report, isCheckingAi = false) }
        }
    }

    // ── Ask AI Chat & Inline Review Card ──────────────────────────────────

    fun sendChatQuestion(question: String) {
        val text = question.trim()
        if (text.isEmpty() || _uiState.value.aiQueryLoading) return

        val historySnapshot = _uiState.value.book.aiMessages
        val userMsg = LedgerAiMessage(role = "user", text = text)
        val streamingId = UUID.randomUUID().toString()
        updateBook { book ->
            book.copy(aiMessages = (book.aiMessages + userMsg).takeLast(40))
        }
        _uiState.update { it.copy(aiQueryLoading = true, aiPendingAction = null) }

        viewModelScope.launch {
            var streamedBubbleAdded = false
            val result = runCatching {
                queryEngine.answerQuestion(
                    question = text,
                    book = _uiState.value.book,
                    history = historySnapshot,
                    onStreamChunk = { partial ->
                        val msg = LedgerAiMessage(
                            id = streamingId,
                            role = "assistant",
                            text = partial,
                            usedRuleFastPath = false,
                        )
                        _uiState.update { state ->
                            val curMsgs = state.book.aiMessages
                            val nextMsgs = if (streamedBubbleAdded) {
                                curMsgs.map { if (it.id == streamingId) msg else it }
                            } else {
                                streamedBubbleAdded = true
                                (curMsgs + msg).takeLast(40)
                            }
                            state.copy(book = state.book.copy(aiMessages = nextMsgs))
                        }
                    },
                )
            }.getOrElse {
                com.aline.jier.jier.ai.ChatAnswerResult(
                    replyText = "本地查询遇到小波动，请重试或精简问句。",
                    usedRuleFastPath = true,
                )
            }
            val requiresManualConfirm = when (val action = result.pendingAction) {
                is PendingChatAction.Delete -> true
                is PendingChatAction.Add -> action.drafts.size > 1
                is PendingChatAction.UpdateCategory -> false
                null -> false
            }
            val autoConfirmed = if (!requiresManualConfirm) {
                result.pendingAction?.let { executeChatActionNow(it) }
            } else null
            val assistantMsg = LedgerAiMessage(
                id = if (streamedBubbleAdded) streamingId else UUID.randomUUID().toString(),
                role = "assistant",
                text = autoConfirmed?.first ?: result.replyText,
                links = (autoConfirmed?.second.orEmpty() + result.links).distinctBy { it.label + it.entryIds.joinToString() },
                usedRuleFastPath = result.usedRuleFastPath,
                brainNote = result.brainNote.takeIf { it.isNotBlank() } ?: if (autoConfirmed != null) "AI 已自动确认并入账" else "",
            )
            updateBook { book ->
                val hitIds = assistantMsg.links.flatMap { it.entryIds }.distinct().takeLast(80)
                val nextMsgs = if (streamedBubbleAdded) {
                    book.aiMessages.map { if (it.id == streamingId) assistantMsg else it }
                } else {
                    (book.aiMessages + assistantMsg).takeLast(40)
                }
                book.copy(
                    aiMessages = nextMsgs,
                    aiFocusEntryIds = hitIds.ifEmpty { book.aiFocusEntryIds },
                )
            }
            _uiState.update {
                it.copy(
                    aiQueryLoading = false,
                    aiPendingAction = if (requiresManualConfirm) result.pendingAction else null,
                )
            }
        }
    }

    private fun executeChatActionNow(action: PendingChatAction): Pair<String, List<ChatLink>>? {
        val settings = _uiState.value.book.settings
        return when (action) {
            is PendingChatAction.Add -> {
                val chosen = action.drafts.filter { it.selected }.ifEmpty { action.drafts }
                if (chosen.isEmpty()) return null
                val createdIds = mutableListOf<String>()
                chosen.forEach { d ->
                    val entry = LedgerEntry(
                        title = d.title,
                        merchant = d.merchant,
                        amount = d.amount,
                        currency = d.currency,
                        categoryId = d.categoryId,
                        type = d.type,
                        channel = d.channel,
                        occurredAt = d.occurredDate.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString(),
                        note = d.note,
                        tags = listOf("AI自动确认", "AI速记"),
                    )
                    createdIds += entry.id
                    upsertEntry(entry)
                }
                val line = if (chosen.size == 1) {
                    val d = chosen.first()
                    val cat = AppCategories.byId(d.categoryId, settings)
                    "AI 已自动确认并记账：「${d.title}」${Currencies.of(d.currency).format(d.amount)}（${cat.emoji} ${cat.name}）。"
                } else {
                    "AI 已自动确认并记录 ${chosen.size} 笔流水。"
                }
                line to listOf(ChatLink("点击查看/微调刚记录的流水", createdIds))
            }
            is PendingChatAction.UpdateCategory -> {
                val cat = AppCategories.byId(action.newCategoryId, settings)
                upsertEntry(
                    action.entry.copy(
                        categoryId = action.newCategoryId,
                        tags = action.entry.tags.filterNot { it == NEEDS_REVIEW_TAG },
                    )
                )
                val line = "AI 已自动确认将「${action.entry.title.ifBlank { action.entry.merchant }}」的分类更新为「${cat.emoji} ${cat.name}」。"
                line to listOf(ChatLink("查看该流水", listOf(action.entry.id)))
            }
            is PendingChatAction.Delete -> {
                deleteEntry(action.entry.id)
                val line = "AI 已确认删除「${action.entry.title.ifBlank { action.entry.merchant }}」(${Currencies.of(action.entry.currency).format(action.entry.amount)})。"
                line to emptyList()
            }
        }
    }

    fun toggleDraftSelection(draftId: String) {
        val action = _uiState.value.aiPendingAction as? PendingChatAction.Add ?: return
        _uiState.update {
            it.copy(
                aiPendingAction = PendingChatAction.Add(
                    action.drafts.map { d -> if (d.id == draftId) d.copy(selected = !d.selected) else d }
                )
            )
        }
    }

    fun updateDraft(updated: TransactionDraft) {
        val action = _uiState.value.aiPendingAction as? PendingChatAction.Add ?: return
        _uiState.update {
            it.copy(
                aiPendingAction = PendingChatAction.Add(
                    action.drafts.map { d -> if (d.id == updated.id) updated else d }
                )
            )
        }
    }

    fun confirmPendingChatAction() {
        val action = _uiState.value.aiPendingAction ?: return
        when (action) {
            is PendingChatAction.Add -> {
                val chosen = action.drafts.filter { it.selected }
                if (chosen.isEmpty()) return
                val createdIds = mutableListOf<String>()
                chosen.forEach { d ->
                    val entry = LedgerEntry(
                        title = d.title,
                        merchant = d.merchant,
                        amount = d.amount,
                        currency = d.currency,
                        categoryId = d.categoryId,
                        type = d.type,
                        channel = d.channel,
                        occurredAt = d.occurredDate.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString(),
                        note = d.note,
                        tags = listOf("AI速记"),
                    )
                    createdIds += entry.id
                    upsertEntry(entry)
                }
                val line = if (chosen.size == 1) {
                    val d = chosen.first()
                    "已记录「${d.title}」${Currencies.of(d.currency).format(d.amount)}（${AppCategories.byId(d.categoryId).name}）。"
                } else {
                    "已记录 ${chosen.size} 笔流水。"
                }
                val msg = LedgerAiMessage(
                    role = "assistant",
                    text = line,
                    links = listOf(ChatLink("查看刚记录的流水", createdIds)),
                    usedRuleFastPath = true,
                )
                updateBook { it.copy(aiMessages = (it.aiMessages + msg).takeLast(40)) }
            }
            is PendingChatAction.UpdateCategory -> {
                upsertEntry(action.entry.copy(categoryId = action.newCategoryId))
                val msg = LedgerAiMessage(
                    role = "assistant",
                    text = "已将「${action.entry.title.ifBlank { action.entry.merchant }}」的分类更新为「${AppCategories.byId(action.newCategoryId).name}」。",
                    links = listOf(ChatLink("查看该流水", listOf(action.entry.id))),
                    usedRuleFastPath = true,
                )
                updateBook { it.copy(aiMessages = (it.aiMessages + msg).takeLast(40)) }
            }
            is PendingChatAction.Delete -> {
                deleteEntry(action.entry.id)
                val msg = LedgerAiMessage(
                    role = "assistant",
                    text = "已删除「${action.entry.title.ifBlank { action.entry.merchant }}」。",
                    usedRuleFastPath = true,
                )
                updateBook { it.copy(aiMessages = (it.aiMessages + msg).takeLast(40)) }
            }
        }
        _uiState.update { it.copy(aiPendingAction = null) }
    }

    fun dismissPendingChatAction() {
        _uiState.update { it.copy(aiPendingAction = null) }
    }

    fun clearAiChat() {
        queryEngine.resetContext()
        updateBook { it.copy(aiMessages = emptyList(), aiFocusEntryIds = emptyList()) }
        _uiState.update { it.copy(aiPendingAction = null) }
    }

    fun explainAnomaly(entryId: String, summary: String) {
        viewModelScope.launch {
            val book = _uiState.value.book
            val text = if (aiEngine.isReady(book.settings)) {
                aiEngine.generateOnce(
                    model = aiEngine.activeChatModel(book.settings),
                    systemPrompt = "你是个人财务风控助手，用一句不超过 40 字的中文客观解释该笔异常提醒并给出核对建议，禁止改动或编造数字。",
                    userPrompt = summary,
                    maxTokens = 96,
                    temperature = 0.2,
                    noThink = true,
                )?.takeIf { isGroundedNumericReply(summary, it) }
            } else null
            val finalLine = text?.takeIf { it.isNotBlank() }
                ?: "建议核对银行或支付渠道原文，确认是否为商户重复扣款或一次性大额支出。"
            _uiState.update {
                it.copy(anomalyExplanations = it.anomalyExplanations + (entryId to finalLine))
            }
        }
    }

    // ── Export & Encrypted Backup ──────────────────────────────────────────

    fun exportReports(treeUri: Uri) {
        viewModelScope.launch {
            runCatching { storage.exportReportsToFolder(treeUri, _uiState.value.book) }
                .onSuccess { files -> showBanner("已导出 ${files.size} 份文件（CSV 与 JSON 快照）") }
                .onFailure { showBanner("导出失败：${it.message}", isError = true) }
        }
    }

    fun exportReportsToDownloads() {
        viewModelScope.launch {
            runCatching { storage.exportReportsToDownloads(_uiState.value.book) }
                .onSuccess { files -> showBanner("已导出 ${files.size} 份报表到下载目录（${files.firstOrNull().orEmpty()}）") }
                .onFailure { showBanner("导出报表失败：${it.message}", isError = true) }
        }
    }

    fun exportEncryptedBackup(uri: Uri, password: String) {
        if (password.length < 4) {
            showBanner("备份口令至少需要 4 位", isError = true)
            return
        }
        viewModelScope.launch {
            runCatching { storage.exportEncryptedBackup(uri, _uiState.value.book, password) }
                .onSuccess { showBanner("已导出加密备份文件") }
                .onFailure { showBanner("备份失败：${it.message}", isError = true) }
        }
    }

    fun exportEncryptedBackupToDownloads(password: String) {
        if (password.length < 4) {
            showBanner("备份口令至少需要 4 位", isError = true)
            return
        }
        viewModelScope.launch {
            runCatching { storage.exportEncryptedBackupToDownloads(_uiState.value.book, password) }
                .onSuccess { location -> showBanner("已导出加密备份到：$location") }
                .onFailure { showBanner("备份失败：${it.message}", isError = true) }
        }
    }

    fun exportEncryptedBackupForShare(password: String, onReady: (File) -> Unit) {
        if (password.length < 4) {
            showBanner("备份口令至少需要 4 位", isError = true)
            return
        }
        viewModelScope.launch {
            runCatching { storage.exportEncryptedBackupForShare(_uiState.value.book, password) }
                .onSuccess { file -> onReady(file) }
                .onFailure { showBanner("生成分享备份失败：${it.message}", isError = true) }
        }
    }

    fun importBackup(uri: Uri, password: String?) {
        viewModelScope.launch {
            runCatching { storage.importBackupFromUri(uri, password) }
                .onSuccess { imported ->
                    updateBook { imported }
                    showBanner("已恢复账本（共 ${imported.entries.size} 笔流水）")
                }
                .onFailure { showBanner("恢复失败：${it.message}", isError = true) }
        }
    }

    // ── Cloud E2EE Sync ────────────────────────────────────────────────────

    fun saveCloudConfig(serverUrl: String, vaultId: String, syncToken: String, e2eePassphrase: String) {
        storage.saveCloudCredentials(syncToken.trim(), e2eePassphrase)
        updateSettings {
            it.copy(
                cloudServerUrl = serverUrl.trim(),
                cloudVaultId = vaultId.trim(),
            )
        }
        _uiState.update {
            it.copy(
                cloudSyncToken = syncToken.trim(),
                cloudPassphrase = e2eePassphrase,
                cloudStatusText = "",
            )
        }
        showBanner("云端加密同步配置已保存")
    }

    fun testCloudConnection(serverUrl: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudSyncing = true, cloudStatusText = "正在测试连接…") }
            cloudSync.testHealth(serverUrl)
                .onSuccess { proto ->
                    val boot = cloudSync.fetchBootstrap(serverUrl).getOrNull()
                    _uiState.update {
                        it.copy(
                            isCloudSyncing = false,
                            cloudInitialized = boot?.initialized ?: it.cloudInitialized,
                            cloudAllowRegistration = boot?.allowSelfRegistration ?: it.cloudAllowRegistration,
                            cloudStatusText = "连接正常（协议：$proto）",
                        )
                    }
                    showBanner("云端服务器连接成功")
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isCloudSyncing = false, cloudStatusText = "连接失败：${err.message}")
                    }
                    showBanner("连接失败：${err.message}", isError = true)
                }
        }
    }

    fun fetchCloudBootstrap(serverUrl: String) {
        if (serverUrl.isBlank()) return
        viewModelScope.launch {
            cloudSync.fetchBootstrap(serverUrl).onSuccess { boot ->
                _uiState.update {
                    it.copy(
                        cloudInitialized = boot.initialized,
                        cloudAllowRegistration = boot.allowSelfRegistration,
                    )
                }
            }
        }
    }

    private fun applyCloudAuthSuccess(serverUrl: String, auth: com.aline.jier.jier.data.CloudAccountAuthOutcome) {
        pendingCloud2faPassword = ""
        val effectiveMasterKey = auth.masterKey.ifBlank { _uiState.value.cloudPassphrase }
        storage.saveCloudAccountSession(
            sessionToken = auth.sessionToken,
            username = auth.username,
            displayName = auth.displayName,
            role = auth.role,
            hasKeyBundle = auth.hasKeyBundle,
            masterKey = effectiveMasterKey,
        )
        val currentVault = _uiState.value.book.settings.cloudVaultId.trim()
        val chosenVault = auth.defaultVaultId.ifBlank { auth.vaultIds.firstOrNull().orEmpty() }
        val vaultChanged = currentVault != chosenVault
        val cleanUrl = serverUrl.trim().trimEnd('/')
        updateBook(triggerAutoSync = false) { prev ->
            prev.copy(
                settings = prev.settings.copy(
                    cloudSyncEnabled = true,
                    cloudServerUrl = cleanUrl,
                    cloudVaultId = chosenVault,
                    cloudLastSyncedVersion = if (vaultChanged) 0L else prev.settings.cloudLastSyncedVersion,
                )
            )
        }
        _uiState.update {
            it.copy(
                isCloudSyncing = false,
                cloudSessionToken = auth.sessionToken,
                cloudUsername = auth.username,
                cloudDisplayName = auth.displayName,
                cloudRole = auth.role,
                cloudHasKeyBundle = auth.hasKeyBundle,
                cloudVaultList = auth.vaultIds,
                cloudPassphrase = effectiveMasterKey,
                cloudInitialized = true,
                cloudPending2faTicket = null,
                cloudNewRecoveryKey = auth.recoveryKeyJustCreated ?: it.cloudNewRecoveryKey,
                cloudStatusText = if (auth.masterKey.isNotBlank()) {
                    "已登录并自动解封端到端主密钥（${auth.displayName.ifBlank { auth.username }}）"
                } else {
                    "账号已登录（${auth.username}），可输入独立账本口令或沿用本机主口令"
                },
            )
        }
        if (chosenVault.isNotBlank() && effectiveMasterKey.isNotBlank()) {
            viewModelScope.launch {
                // Merge any extra duplicate vaults under the same username before syncing to primary vault
                if (auth.vaultIds.size > 1) {
                    val mergeBase = _uiState.value.book
                    var merged = mergeBase
                    for (otherId in auth.vaultIds) {
                        if (otherId == chosenVault) continue
                        val pulled = cloudSync.pullAndMerge(
                            serverUrl = cleanUrl,
                            vaultId = otherId,
                            syncToken = auth.sessionToken,
                            passphrase = effectiveMasterKey,
                            localBook = merged,
                        )
                        if (pulled.isSuccess) {
                            merged = pulled.getOrThrow().mergedBook.copy(
                                settings = merged.settings.copy(
                                    cloudVaultId = chosenVault,
                                    cloudLastSyncedVersion = merged.settings.cloudLastSyncedVersion,
                                )
                            )
                        }
                    }
                    acceptCloudSnapshot(mergeBase, merged)
                }
                runAutoCloudSync(
                    serverUrl = cleanUrl,
                    vaultId = chosenVault,
                    bearer = auth.sessionToken,
                    passphrase = effectiveMasterKey,
                    announce = true,
                )
            }
        }
    }

    fun loginCloudAccount(serverUrl: String, username: String, password: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudSyncing = true, cloudStatusText = "正在登录并本地解封主密钥…") }
            cloudSync.loginAccount(serverUrl, username, password)
                .onSuccess { res ->
                    if (res.requires2fa && !res.pending2faTicket.isNullOrBlank()) {
                        pendingCloud2faPassword = password
                        _uiState.update {
                            it.copy(
                                isCloudSyncing = false,
                                cloudPending2faTicket = res.pending2faTicket,
                                cloudStatusText = "密码已验证！请输入 2FA 验证器 6 位动态码或恢复码",
                            )
                        }
                    } else {
                        applyCloudAuthSuccess(serverUrl, res)
                        showBanner("云端账号登录成功")
                    }
                }
                .onFailure { err ->
                    pendingCloud2faPassword = ""
                    _uiState.update {
                        it.copy(isCloudSyncing = false, cloudStatusText = "登录失败：${err.message}")
                    }
                    showBanner("登录失败：${err.message}", isError = true)
                }
        }
    }

    fun submitCloud2fa(serverUrl: String, code: String) {
        val ticket = _uiState.value.cloudPending2faTicket ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudSyncing = true, cloudStatusText = "正在校验 2FA 并解封主密钥…") }
            cloudSync.verify2faLogin(serverUrl, ticket, code, pendingCloud2faPassword)
                .onSuccess { res ->
                    applyCloudAuthSuccess(serverUrl, res)
                    showBanner("2FA 验证通过并已解封主密钥")
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isCloudSyncing = false, cloudStatusText = "2FA 验证失败：${err.message}")
                    }
                    showBanner("2FA 验证失败：${err.message}", isError = true)
                }
        }
    }

    fun registerCloudAccount(
        serverUrl: String,
        username: String,
        displayName: String,
        password: String,
        isSetupAdmin: Boolean,
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudSyncing = true, cloudStatusText = "正在本地生成主密钥与恢复私钥并注册…") }
            cloudSync.registerOrSetupAdmin(serverUrl, username, displayName, password, isSetupAdmin)
                .onSuccess { res ->
                    applyCloudAuthSuccess(serverUrl, res)
                    showBanner("注册成功！请立即保存生成的恢复私钥")
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isCloudSyncing = false, cloudStatusText = "注册失败：${err.message}")
                    }
                    showBanner("注册失败：${err.message}", isError = true)
                }
        }
    }

    fun recoverCloudPassword(serverUrl: String, username: String, recoveryKey: String, newPassword: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudSyncing = true, cloudStatusText = "正在用恢复私钥校验并重封主密钥…") }
            cloudSync.recoverPasswordWithPrivateKey(serverUrl, username, recoveryKey, newPassword)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isCloudSyncing = false,
                            cloudStatusText = "密码已通过恢复私钥重置成功！请使用新密码登录",
                        )
                    }
                    showBanner("密码已重置，请用新密码登录")
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isCloudSyncing = false, cloudStatusText = "恢复失败：${err.message}")
                    }
                    showBanner("恢复失败：${err.message}", isError = true)
                }
        }
    }

    fun logoutCloudAccount() {
        val url = _uiState.value.book.settings.cloudServerUrl
        val token = _uiState.value.cloudSessionToken
        storage.clearCloudAccountSession()
        pendingCloud2faPassword = ""
        _uiState.update {
            it.copy(
                cloudSessionToken = "",
                cloudUsername = "",
                cloudDisplayName = "",
                cloudRole = "",
                cloudHasKeyBundle = false,
                cloudVaultList = emptyList(),
                cloudPassphrase = "",
                cloudPending2faTicket = null,
                cloudNewRecoveryKey = null,
                cloudStatusText = "已退出云端账号并清除本机缓存主密钥",
            )
        }
        viewModelScope.launch {
            if (url.isNotBlank() && token.isNotBlank()) {
                cloudSync.logoutSession(url, token)
            }
        }
    }

    fun dismissCloudRecoveryKey() {
        _uiState.update { it.copy(cloudNewRecoveryKey = null) }
    }

    fun syncCloudPushOrMerge(serverUrl: String, vaultId: String, syncToken: String, e2eePassphrase: String) {
        val state = _uiState.value
        val bearer = syncToken.trim().ifBlank { state.cloudSessionToken }
        val effectivePass = e2eePassphrase.ifBlank { state.cloudPassphrase.ifBlank { sessionPassphrase.orEmpty() } }
        val savedPass = e2eePassphrase.ifBlank { state.cloudPassphrase }
        storage.saveCloudCredentials(syncToken.trim(), savedPass)
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudSyncing = true, cloudStatusText = "正在本地加密并同步…") }
            val syncBase = _uiState.value.book
            cloudSync.pushOrMerge(
                serverUrl = serverUrl,
                vaultId = vaultId,
                syncToken = bearer,
                passphrase = effectivePass,
                localBook = syncBase,
            ).onSuccess { outcome ->
                if (!acceptCloudSnapshot(syncBase, outcome.mergedBook)) return@onSuccess
                _uiState.update {
                    it.copy(
                        isCloudSyncing = false,
                        cloudSyncToken = syncToken.trim(),
                        cloudPassphrase = savedPass,
                        cloudStatusText = if (outcome.mergedWithRemote) {
                            "已与云端双向合并并推送至 v${outcome.remoteVersion}"
                        } else {
                            "已端到端加密上传至 v${outcome.remoteVersion}"
                        },
                    )
                }
                showBanner("云端同步完成（v${outcome.remoteVersion}）")
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isCloudSyncing = false, cloudStatusText = "同步失败：${err.message}")
                }
                showBanner("云端同步失败：${err.message}", isError = true)
            }
        }
    }

    fun syncCloudPullAndMerge(serverUrl: String, vaultId: String, syncToken: String, e2eePassphrase: String) {
        val state = _uiState.value
        val bearer = syncToken.trim().ifBlank { state.cloudSessionToken }
        val effectivePass = e2eePassphrase.ifBlank { state.cloudPassphrase.ifBlank { sessionPassphrase.orEmpty() } }
        val savedPass = e2eePassphrase.ifBlank { state.cloudPassphrase }
        storage.saveCloudCredentials(syncToken.trim(), savedPass)
        viewModelScope.launch {
            _uiState.update { it.copy(isCloudSyncing = true, cloudStatusText = "正在拉取云端密文并合并…") }
            val syncBase = _uiState.value.book
            cloudSync.pullAndMerge(
                serverUrl = serverUrl,
                vaultId = vaultId,
                syncToken = bearer,
                passphrase = effectivePass,
                localBook = syncBase,
            ).onSuccess { outcome ->
                if (!acceptCloudSnapshot(syncBase, outcome.mergedBook)) return@onSuccess
                _uiState.update {
                    it.copy(
                        isCloudSyncing = false,
                        cloudSyncToken = syncToken.trim(),
                        cloudPassphrase = savedPass,
                        cloudStatusText = "已解密合并云端 v${outcome.remoteVersion}（共 ${outcome.mergedBook.entries.size} 笔）",
                    )
                }
                showBanner("已拉取合并云端账本 v${outcome.remoteVersion}")
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isCloudSyncing = false, cloudStatusText = "拉取失败：${err.message}")
                }
                showBanner("云端拉取失败：${err.message}", isError = true)
            }
        }
    }
}
