package com.aline.jier.jier

import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.ui.BannerMessage
import com.aline.jier.jier.ui.ChaoxiViewModel
import com.aline.jier.jier.ui.VaultAuthState
import com.aline.jier.jier.ui.components.ChaoxiTab
import com.aline.jier.jier.ui.components.FloatingNavDock
import com.aline.jier.jier.ui.components.ShakeToHideEffect
import com.aline.jier.jier.ui.screens.AddEntrySheet
import com.aline.jier.jier.ui.screens.AskAiScreen
import com.aline.jier.jier.ui.screens.HomeScreen
import com.aline.jier.jier.ui.screens.InsightsScreen
import com.aline.jier.jier.ui.screens.PlanScreen
import com.aline.jier.jier.ui.screens.SettingsAndVaultScreen
import com.aline.jier.jier.ui.screens.SettingsSubRoute
import com.aline.jier.jier.ui.screens.SpendMapScreen
import com.aline.jier.jier.ui.screens.TransactionDetailSheet
import com.aline.jier.jier.ui.screens.TransactionsScreen
import com.aline.jier.jier.ui.screens.VaultAuthScreen
import com.aline.jier.jier.ui.theme.ChaoxiTheme

private sealed interface OverlayRoute {
    data class Settings(val sub: SettingsSubRoute = SettingsSubRoute.MAIN) : OverlayRoute
    data object SpendMap : OverlayRoute
}

class MainActivity : FragmentActivity() {
    private val viewModel: ChaoxiViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ChaoxiRootApp(viewModel = viewModel, activity = this)
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onAppResumed(this)
    }

    override fun onPause() {
        viewModel.onAppPaused()
        super.onPause()
    }
}

@Composable
private fun ChaoxiRootApp(
    viewModel: ChaoxiViewModel,
    activity: FragmentActivity,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.book.settings
    var overlay by remember { mutableStateOf<OverlayRoute?>(null) }
    var showAddSheet by remember { mutableStateOf(false) }
    var addVoiceMode by remember { mutableStateOf(false) }
    var editingEntry by remember { mutableStateOf<LedgerEntry?>(null) }
    var inspectingEntry by remember { mutableStateOf<LedgerEntry?>(null) }

    LaunchedEffect(uiState.authState, settings.allowScreenshots) {
        viewModel.applyScreenshotPrivacy(activity)
    }

    ChaoxiTheme(
        themeMode = settings.themeMode,
        palette = settings.themePalette,
        useDynamicColor = settings.useDynamicColor,
        amoledDark = settings.amoledDark,
        maskAmounts = settings.maskAmounts,
        language = settings.language,
    ) {
        if (uiState.authState == VaultAuthState.Unlocked) {
            ShakeToHideEffect(
                enabled = settings.shakeToHideAmounts,
                onShake = viewModel::toggleMaskAmounts,
            )
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                when (uiState.authState) {
                    VaultAuthState.NeedsSetup -> {
                        VaultAuthScreen(
                            isSetup = true,
                            biometricAvailable = uiState.biometricAvailable,
                            biometricSaved = uiState.biometricSaved,
                            activity = activity,
                            onCreateVault = viewModel::createVault,
                            onUnlockPassphrase = {},
                            onUnlockBiometric = {},
                            onResetVault = viewModel::resetVaultCompletely,
                        )
                    }
                    VaultAuthState.Locked -> {
                        VaultAuthScreen(
                            isSetup = false,
                            biometricAvailable = uiState.biometricAvailable,
                            biometricSaved = uiState.biometricSaved,
                            activity = activity,
                            onCreateVault = { _, _, _ -> },
                            onUnlockPassphrase = viewModel::unlockWithPassphrase,
                            onUnlockBiometric = viewModel::unlockWithBiometrics,
                            onResetVault = viewModel::resetVaultCompletely,
                        )
                    }
                    VaultAuthState.Unlocked -> {
                        val aiModelReady = viewModel.aiEngine.isReady(settings)
                        AnimatedContent(
                            targetState = overlay,
                            transitionSpec = {
                                if (targetState != null) {
                                    (slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it / 8 } + fadeIn(tween(240))) togetherWith
                                        (scaleOut(targetScale = 0.96f, animationSpec = tween(200)) + fadeOut(tween(180)))
                                } else {
                                    (scaleIn(initialScale = 0.96f, animationSpec = tween(240)) + fadeIn(tween(220))) togetherWith
                                        (slideOutVertically(tween(220)) { it / 8 } + fadeOut(tween(180)))
                                }
                            },
                            label = "overlayTransition",
                        ) { currentOverlay ->
                        when (currentOverlay) {
                            is OverlayRoute.Settings -> {
                                BackHandler { overlay = null }
                                SettingsAndVaultScreen(
                                    uiState = uiState,
                                    initialSubRoute = currentOverlay.sub,
                                    onBack = { overlay = null },
                                    onOpenNotificationAccess = viewModel.autoCapture::openNotificationAccessSettings,
                                    onOpenAppDetails = viewModel.autoCapture::openAppDetailsSettings,
                                    onOpenBatterySettings = viewModel.autoCapture::openBatteryOptimizationSettings,
                                    onSyncCapture = { viewModel.syncAutoCaptureNow(silent = false) },
                                    onToggleNotificationSource = viewModel::toggleNotificationSource,
                                    onClearRawNotifications = viewModel::clearRawNotifications,
                                    onBackfillRaw = viewModel::backfillRawNotification,
                                    onRescueRawWithBrain = viewModel::rescueRawNotificationWithBrain,
                                    onUpdateEntryCategory = { entry, newCat ->
                                        viewModel.upsertEntry(entry.copy(categoryId = newCat))
                                    },
                                    onUpsertCustomCategory = viewModel::upsertCustomCategory,
                                    onDeleteCustomCategory = viewModel::deleteCustomCategory,
                                    onUpsertRule = viewModel::upsertRule,
                                    onDeleteRule = viewModel::deleteRule,
                                    onSetCurrencyRate = viewModel::setCurrencyRate,
                                    onRefreshExchangeRates = { viewModel.refreshLiveExchangeRates(force = true, silent = false) },
                                    onUpdateSettings = { transform ->
                                        viewModel.updateSettings(transform)
                                        viewModel.applyScreenshotPrivacy(activity)
                                    },
                                    onToggleBiometric = viewModel::toggleBiometricUnlock,
                                    onChangePassphrase = viewModel::changeVaultPassphrase,
                                    onStartDownload = viewModel::startModelDownload,
                                    onCancelDownload = viewModel::cancelModelDownload,
                                    onDeleteModel = viewModel::deleteModel,
                                    onRunSelfCheck = viewModel::runAiSelfCheck,
                                    onExportReports = viewModel::exportReports,
                                    onExportReportsToDownloads = viewModel::exportReportsToDownloads,
                                    onExportBackup = viewModel::exportEncryptedBackup,
                                    onExportBackupToDownloads = viewModel::exportEncryptedBackupToDownloads,
                                    onExportBackupForShare = viewModel::exportEncryptedBackupForShare,
                                    onImportBackup = viewModel::importBackup,
                                    isEncryptedBackupUri = viewModel.storage::isEncryptedBackupFile,
                                    onNotifyBanner = viewModel::showBanner,
                                    onSaveCloudConfig = viewModel::saveCloudConfig,
                                    onTestCloudConnection = viewModel::testCloudConnection,
                                    onFetchCloudBootstrap = viewModel::fetchCloudBootstrap,
                                    onCloudLogin = viewModel::loginCloudAccount,
                                    onCloudSubmit2fa = viewModel::submitCloud2fa,
                                    onCloudRegister = viewModel::registerCloudAccount,
                                    onCloudRecoverPassword = viewModel::recoverCloudPassword,
                                    onCloudLogout = viewModel::logoutCloudAccount,
                                    onDismissCloudRecoveryKey = viewModel::dismissCloudRecoveryKey,
                                    onSyncCloudPush = viewModel::syncCloudPushOrMerge,
                                    onSyncCloudPull = viewModel::syncCloudPullAndMerge,
                                    onLockNow = {
                                        overlay = null
                                        viewModel.lockVaultNow()
                                    },
                                    onResetVault = {
                                        overlay = null
                                        viewModel.resetVaultCompletely()
                                    },
                                )
                            }
                            OverlayRoute.SpendMap -> {
                                BackHandler { overlay = null }
                                SpendMapScreen(
                                    book = uiState.book,
                                    locationEngine = viewModel.locationEngine,
                                    onBack = { overlay = null },
                                    onUpdateMode = { mode -> viewModel.updateSettings { it.copy(locationMode = mode) } },
                                    onToggleAutoRecord = { v -> viewModel.updateSettings { it.copy(autoRecordLocation = v) } },
                                    onUpsertFavorite = viewModel::upsertFavoriteLocation,
                                    onDeleteFavorite = viewModel::deleteFavoriteLocation,
                                )
                            }
                            null -> {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    AnimatedContent(
                                        targetState = uiState.activeTab,
                                        transitionSpec = {
                                            val forward = targetState.ordinal >= initialState.ordinal
                                            val offset: (Int) -> Int = { full -> if (forward) full / 12 else -full / 12 }
                                            (slideInHorizontally(tween(240, easing = FastOutSlowInEasing), offset) + fadeIn(tween(220))) togetherWith
                                                (slideOutHorizontally(tween(200, easing = FastOutSlowInEasing)) { -offset(it) } + fadeOut(tween(160)))
                                        },
                                        label = "tabSlideTransition",
                                    ) { tab ->
                                        when (tab) {
                                            ChaoxiTab.Home -> HomeScreen(
                                                uiState = uiState,
                                                aiModelReady = aiModelReady,
                                                onToggleMask = viewModel::toggleMaskAmounts,
                                                onSyncCapture = { viewModel.syncAutoCaptureNow(silent = false) },
                                                onOpenSettings = { overlay = OverlayRoute.Settings() },
                                                onOpenNeedsReview = { overlay = OverlayRoute.Settings(SettingsSubRoute.NEEDS_REVIEW) },
                                                onOpenRawNotifications = { overlay = OverlayRoute.Settings(SettingsSubRoute.RAW_NOTIFICATIONS) },
                                                onOpenBrainConsole = { overlay = OverlayRoute.Settings(SettingsSubRoute.AI_BRAIN_CONSOLE) },
                                                onOpenSpendMap = { overlay = OverlayRoute.SpendMap },
                                                onOpenVoiceAdd = {
                                                    editingEntry = null
                                                    addVoiceMode = true
                                                    showAddSheet = true
                                                },
                                                onOpenAskAi = { viewModel.selectTab(ChaoxiTab.AskAi) },
                                                onOpenTab = viewModel::selectTab,
                                                onEntryClick = { inspectingEntry = it },
                                                onExplainAnomaly = viewModel::explainAnomaly,
                                            )
                                            ChaoxiTab.Transactions -> TransactionsScreen(
                                                book = uiState.book,
                                                highlightedEntryIds = uiState.highlightedEntryIds,
                                                onClearHighlight = viewModel::clearHighlightedEntries,
                                                onEditEntry = {
                                                    editingEntry = it
                                                    addVoiceMode = false
                                                    showAddSheet = true
                                                },
                                                onDeleteEntry = viewModel::deleteEntry,
                                                onApproveEntry = viewModel::upsertEntry,
                                                onRestoreEntry = viewModel::upsertEntry,
                                            )
                                            ChaoxiTab.AskAi -> AskAiScreen(
                                                uiState = uiState,
                                                aiModelReady = aiModelReady,
                                                activeInstalledModel = viewModel.aiEngine.activeChatModel(settings),
                                                onSendQuestion = viewModel::sendChatQuestion,
                                                onToggleDraft = viewModel::toggleDraftSelection,
                                                onUpdateDraft = viewModel::updateDraft,
                                                onConfirmAction = viewModel::confirmPendingChatAction,
                                                onDismissAction = viewModel::dismissPendingChatAction,
                                                onClearChat = viewModel::clearAiChat,
                                                onOpenModelSettings = { overlay = OverlayRoute.Settings(SettingsSubRoute.AI_MODEL) },
                                                onStartModelDownload = viewModel::startModelDownload,
                                                onOpenLink = { link ->
                                                    when {
                                                        link.targetTab == "plan" -> viewModel.selectTab(ChaoxiTab.Plan)
                                                        link.entryIds.isNotEmpty() -> viewModel.openHighlightedEntries(link.entryIds)
                                                    }
                                                },
                                            )
                                            ChaoxiTab.Plan -> PlanScreen(
                                                book = uiState.book,
                                                onUpsertBudget = viewModel::upsertBudget,
                                                onDeleteBudget = viewModel::deleteBudget,
                                                onUpsertGoal = viewModel::upsertGoal,
                                                onAddToGoal = viewModel::addToGoal,
                                                onDeleteGoal = viewModel::deleteGoal,
                                                onUpsertSubscription = viewModel::upsertSubscription,
                                                onDeleteSubscription = viewModel::deleteSubscription,
                                                onUpsertPeriod = viewModel::upsertPeriod,
                                                onDeletePeriod = viewModel::deletePeriod,
                                                onUpsertAccount = viewModel::upsertAssetAccount,
                                                onDeleteAccount = viewModel::deleteAssetAccount,
                                            )
                                            ChaoxiTab.Insights -> InsightsScreen(
                                                book = uiState.book,
                                                onOpenSpendMap = { overlay = OverlayRoute.SpendMap },
                                                onOpenAskAi = { viewModel.selectTab(ChaoxiTab.AskAi) },
                                                onDrillDownEntries = viewModel::openHighlightedEntries,
                                            )
                                        }
                                    }

                                    val density = LocalDensity.current
                                    val isImeOpen = WindowInsets.ime.getBottom(density) >
                                        WindowInsets.navigationBars.getBottom(density)
                                    AnimatedVisibility(
                                        visible = !isImeOpen,
                                        enter = fadeIn(tween(150)) + slideInVertically(tween(180)) { it / 2 },
                                        exit = fadeOut(tween(120)) + slideOutVertically(tween(140)) { it / 2 },
                                        modifier = Modifier.align(Alignment.BottomCenter),
                                    ) {
                                        FloatingNavDock(
                                            selectedTab = uiState.activeTab,
                                            onSelectTab = viewModel::selectTab,
                                            onQuickAdd = {
                                                editingEntry = null
                                                addVoiceMode = false
                                                showAddSheet = true
                                            },
                                            onVoiceOrSync = { viewModel.syncAutoCaptureNow(silent = false) },
                                        )
                                    }
                                }
                            }
                        }
                        }
                    }
                }

                // Floating Banner Toast
                AnimatedVisibility(
                    visible = uiState.banner != null,
                    enter = slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { -it } + fadeIn(tween(200)),
                    exit = slideOutVertically(tween(180)) { -it } + fadeOut(tween(160)),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    uiState.banner?.let { banner ->
                        TopBannerPill(banner = banner, onDismiss = viewModel::dismissBanner)
                    }
                }
            }
        }

        inspectingEntry?.let { entry ->
            TransactionDetailSheet(
                entry = entry,
                onDismiss = { inspectingEntry = null },
                onEdit = {
                    inspectingEntry = null
                    editingEntry = entry
                    addVoiceMode = false
                    showAddSheet = true
                },
                onDelete = {
                    inspectingEntry = null
                    viewModel.deleteEntry(entry.id)
                },
            )
        }

        if (showAddSheet) {
            AddEntrySheet(
                initialEntry = editingEntry,
                startInVoiceMode = addVoiceMode,
                locationMode = settings.locationMode,
                favorites = uiState.book.favoriteLocations,
                locationEngine = viewModel.locationEngine,
                customCategories = settings.customCategories,
                onAddCustomCategory = viewModel::upsertCustomCategory,
                onDismiss = {
                    showAddSheet = false
                    editingEntry = null
                },
                onSave = { saved ->
                    viewModel.upsertEntry(saved)
                    showAddSheet = false
                    editingEntry = null
                },
            )
        }
    }
}

@Composable
private fun TopBannerPill(
    banner: BannerMessage,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = CircleShape,
        color = if (banner.isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.inverseSurface,
        contentColor = if (banner.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.inverseOnSurface,
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = banner.text,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = "关闭")
            }
        }
    }
}
