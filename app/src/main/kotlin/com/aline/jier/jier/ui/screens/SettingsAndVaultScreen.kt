package com.aline.jier.jier.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Rule
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhonelinkLock
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aline.jier.jier.ai.LocalAiModel
import com.aline.jier.jier.model.CategorizationRule
import com.aline.jier.jier.model.CustomCategory
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.VaultSettings
import com.aline.jier.jier.model.localizedLabel
import com.aline.jier.jier.model.tr
import com.aline.jier.jier.ui.ChaoxiUiState
import androidx.compose.material.icons.filled.Category
import com.aline.jier.jier.ui.components.ChaoxiCard
import com.aline.jier.jier.ui.components.GroupedList
import com.aline.jier.jier.ui.components.GroupedRow
import com.aline.jier.jier.ui.components.ListItemPosition

enum class SettingsSubRoute {
    MAIN,
    AI_MODEL,
    AI_BRAIN_CONSOLE,
    NEEDS_REVIEW,
    RAW_NOTIFICATIONS,
    NOTIFICATION_SOURCES,
    CUSTOM_CATEGORIES,
    CUSTOM_RULES,
    CURRENCY_RATES,
    APPEARANCE,
    CLOUD_SYNC,
}

@Composable
fun SettingsAndVaultScreen(
    uiState: ChaoxiUiState,
    initialSubRoute: SettingsSubRoute = SettingsSubRoute.MAIN,
    onBack: () -> Unit,
    onOpenNotificationAccess: () -> Unit,
    onOpenAppDetails: () -> Unit = {},
    onOpenBatterySettings: () -> Unit,
    onSyncCapture: () -> Unit,
    onToggleNotificationSource: (String, Boolean) -> Unit,
    onClearRawNotifications: () -> Unit,
    onBackfillRaw: (com.aline.jier.jier.RawNotification, Double, EntryType, String) -> Unit,
    onRescueRawWithBrain: (com.aline.jier.jier.RawNotification) -> Unit,
    onUpdateEntryCategory: (LedgerEntry, String) -> Unit,
    onUpsertCustomCategory: (CustomCategory) -> Unit = {},
    onDeleteCustomCategory: (String) -> Unit = {},
    onUpsertRule: (CategorizationRule) -> Unit,
    onDeleteRule: (String) -> Unit,
    onSetCurrencyRate: (String, Double?) -> Unit,
    onRefreshExchangeRates: () -> Unit = {},
    onUpdateSettings: ((VaultSettings) -> VaultSettings) -> Unit,
    onToggleBiometric: (Boolean) -> Unit,
    onChangePassphrase: (String, String) -> Unit,
    onStartDownload: (LocalAiModel) -> Unit,
    onCancelDownload: (LocalAiModel) -> Unit,
    onDeleteModel: (LocalAiModel) -> Unit,
    onRunSelfCheck: () -> Unit,
    onExportReports: (Uri) -> Unit,
    onExportReportsToDownloads: () -> Unit = {},
    onExportBackup: (Uri, String) -> Unit,
    onExportBackupToDownloads: (String) -> Unit = {},
    onExportBackupForShare: (String, (File) -> Unit) -> Unit = { _, _ -> },
    onImportBackup: (Uri, String?) -> Unit,
    isEncryptedBackupUri: (Uri) -> Boolean,
    onNotifyBanner: (String, Boolean) -> Unit = { _, _ -> },
    onSaveCloudConfig: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onTestCloudConnection: (String) -> Unit = {},
    onFetchCloudBootstrap: (String) -> Unit = {},
    onCloudLogin: (String, String, String) -> Unit = { _, _, _ -> },
    onCloudSubmit2fa: (String, String) -> Unit = { _, _ -> },
    onCloudRegister: (String, String, String, String, Boolean) -> Unit = { _, _, _, _, _ -> },
    onCloudRecoverPassword: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onCloudLogout: () -> Unit = {},
    onDismissCloudRecoveryKey: () -> Unit = {},
    onSyncCloudPush: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onSyncCloudPull: (String, String, String, String) -> Unit = { _, _, _, _ -> },
    onLockNow: () -> Unit,
    onResetVault: () -> Unit,
) {
    var subRoute by remember(initialSubRoute) { mutableStateOf(initialSubRoute) }
    var showChangePassDialog by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var showExportBackupDialog by rememberSaveable { mutableStateOf(false) }
    var exportBackupPassword by rememberSaveable { mutableStateOf("") }
    var pendingImportBackupUriStr by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingImportBackupUri = pendingImportBackupUriStr?.let { runCatching { Uri.parse(it) }.getOrNull() }
    val context = LocalContext.current
    val postNotifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val exportFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onExportReports(uri)
    }
    val backupSavePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        if (uri != null) {
            val pwd = exportBackupPassword
            if (pwd.length >= 4) {
                onExportBackup(uri, pwd)
                exportBackupPassword = ""
            } else {
                onExportBackupToDownloads(pwd)
            }
        }
    }
    val backupOpenPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            if (runCatching { isEncryptedBackupUri(uri) }.getOrDefault(true)) {
                pendingImportBackupUriStr = uri.toString()
            } else {
                onImportBackup(uri, null)
            }
        }
    }

    AnimatedContent(
        targetState = subRoute,
        transitionSpec = {
            val forward = targetState != SettingsSubRoute.MAIN
            if (forward) {
                (slideInHorizontally(tween(260)) { it / 3 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(220)) { -it / 6 } + fadeOut(tween(180)))
            } else {
                (slideInHorizontally(tween(260)) { -it / 4 } + fadeIn(tween(220))) togetherWith
                    (slideOutHorizontally(tween(220)) { it / 3 } + fadeOut(tween(180)))
            }
        },
        label = "settingsSubRouteTransition",
    ) { currentSub ->
    when (currentSub) {
        SettingsSubRoute.AI_MODEL -> LocalAiSettingsPage(
            uiState = uiState,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onSelectModel = { m -> onUpdateSettings { it.copy(localAiModelId = m.id) } },
            onToggleMirror = { v -> onUpdateSettings { it.copy(useMirrorForModelDownload = v) } },
            onUpdateCaptureSpec = { spec -> onUpdateSettings { it.copy(aiCaptureSpec = spec) } },
            onStartDownload = onStartDownload,
            onCancelDownload = onCancelDownload,
            onDeleteModel = onDeleteModel,
            onRunSelfCheck = onRunSelfCheck,
        )
        SettingsSubRoute.AI_BRAIN_CONSOLE -> AiBrainConsolePage(
            uiState = uiState,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onDigestNow = onSyncCapture,
            onOpenModelSettings = { subRoute = SettingsSubRoute.AI_MODEL },
        )
        SettingsSubRoute.NEEDS_REVIEW -> NeedsReviewPage(
            entries = uiState.book.entries,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onFixCategory = onUpdateEntryCategory,
        )
        SettingsSubRoute.RAW_NOTIFICATIONS -> RawNotificationsPage(
            rawList = uiState.rawNotifications,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onClearAll = onClearRawNotifications,
            onBackfill = onBackfillRaw,
            onRescueWithBrain = onRescueRawWithBrain,
        )
        SettingsSubRoute.NOTIFICATION_SOURCES -> NotificationSourcesPage(
            sources = uiState.notificationSources,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onToggle = onToggleNotificationSource,
        )
        SettingsSubRoute.CUSTOM_CATEGORIES -> CustomCategoriesPage(
            customCategories = uiState.book.settings.customCategories,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onUpsertCustomCategory = onUpsertCustomCategory,
            onDeleteCustomCategory = onDeleteCustomCategory,
        )
        SettingsSubRoute.CUSTOM_RULES -> CustomRulesPage(
            rules = uiState.book.customRules,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onUpsertRule = onUpsertRule,
            onDeleteRule = onDeleteRule,
        )
        SettingsSubRoute.CURRENCY_RATES -> CurrencyRatesPage(
            settings = uiState.book.settings,
            isRefreshingRates = uiState.isRefreshingRates,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onToggleAutoUpdate = { enabled -> onUpdateSettings { it.copy(autoUpdateExchangeRates = enabled) } },
            onRefreshLiveRates = onRefreshExchangeRates,
            onSetRate = onSetCurrencyRate,
        )
        SettingsSubRoute.APPEARANCE -> AppearanceSettingsPage(
            settings = uiState.book.settings,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onUpdateSettings = onUpdateSettings,
        )
        SettingsSubRoute.CLOUD_SYNC -> CloudSyncSettingsPage(
            uiState = uiState,
            onBack = { subRoute = SettingsSubRoute.MAIN },
            onSaveConfig = onSaveCloudConfig,
            onTestConnection = onTestCloudConnection,
            onFetchBootstrap = onFetchCloudBootstrap,
            onLoginAccount = onCloudLogin,
            onSubmit2fa = onCloudSubmit2fa,
            onRegisterAccount = onCloudRegister,
            onRecoverPassword = onCloudRecoverPassword,
            onLogoutAccount = onCloudLogout,
            onDismissRecoveryKey = onDismissCloudRecoveryKey,
            onNotify = { msg -> onNotifyBanner(msg, false) },
            onPushSync = onSyncCloudPush,
            onPullSync = onSyncCloudPull,
        )
        SettingsSubRoute.MAIN -> {
            val book = uiState.book
            val settings = book.settings
            val reviewCount = book.entries.count { it.needsReview }
            val stats = uiState.captureStats

            LazyColumn(
                modifier = Modifier.fillMaxSize().statusBarsPadding(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 44.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Google Settings Top Header
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        IconButton(onClick = onBack, modifier = Modifier.padding(start = 0.dp)) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("返回", "Back", "戻る"))
                        }
                        Text(
                            text = tr("设置", "Settings", "設定"),
                            style = MaterialTheme.typography.headlineLarge,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }

                // Core Engine Status Card (Google Pixel style top spotlight card)
                item {
                    val active = uiState.notificationAccessEnabled && settings.autoCaptureEnabled
                    ChaoxiCard(
                        shape = MaterialTheme.shapes.extraLarge,
                        containerColor = if (uiState.notificationAccessEnabled) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f)
                        },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(
                                        color = if (active) MaterialTheme.colorScheme.primary
                                        else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        shape = CircleShape,
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Default.NotificationsActive,
                                    contentDescription = null,
                                    tint = if (active) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tr("通知自动记账", "Auto Capture", "通知自動記帳"),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = when {
                                        !uiState.notificationAccessEnabled -> tr(
                                            "需要授予通知读取权限才能自动记账",
                                            "Grant Notification Access to auto-capture bills",
                                            "自動記帳には通知アクセス権限が必要です",
                                        )
                                        settings.autoCaptureEnabled -> tr(
                                            "运行中 · 已抓 ${stats["capturedTotal"] ?: 0} 条 · 待处理 ${stats["pendingCount"] ?: 0}",
                                            "Active · ${stats["capturedTotal"] ?: 0} captured · ${stats["pendingCount"] ?: 0} pending",
                                            "稼働中 · 取得 ${stats["capturedTotal"] ?: 0} 件 · 待機 ${stats["pendingCount"] ?: 0} 件",
                                        )
                                        else -> tr("已暂停自动入账", "Auto capture paused", "自動記帳を一時停止中")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (uiState.notificationAccessEnabled) {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    } else {
                                        MaterialTheme.colorScheme.error
                                    },
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Switch(
                                checked = settings.autoCaptureEnabled,
                                onCheckedChange = { v -> onUpdateSettings { it.copy(autoCaptureEnabled = v) } },
                            )
                        }
                        if (!uiState.notificationAccessEnabled) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = tr(
                                    "若点开后灰色或被系统拒绝（Android 13+ 受限设置）：先点下方「去解除受限」→ 点击应用详情右上角「⋮」→「允许受限设置」，再回来开「通知使用权」。",
                                    "If blocked by Android 13+ Restricted Settings: tap \"Unlock Restricted\" → tap ⋮ at top-right → \"Allow restricted settings\", then enable Notification Access.",
                                    "Android 13+ の制限付き設定で拒否される場合：「制限解除へ」→ 右上「⋮」→「制限付き設定を許可」の後に通知アクセスをオンにしてください。",
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!uiState.notificationAccessEnabled) {
                                Button(
                                    onClick = {
                                        if (Build.VERSION.SDK_INT >= 33 &&
                                            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                        ) {
                                            postNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        }
                                        onOpenNotificationAccess()
                                    },
                                    modifier = Modifier.weight(1f),
                                    shape = CircleShape,
                                ) {
                                    Text(tr("开启通知权限", "Grant Access", "通知権限を許可"))
                                }
                                OutlinedButton(
                                    onClick = onOpenAppDetails,
                                    modifier = Modifier.weight(1f),
                                    shape = CircleShape,
                                ) {
                                    Text(tr("去解除受限", "Unlock Restricted", "制限解除へ"))
                                }
                            } else {
                                FilledTonalButton(onClick = onSyncCapture, modifier = Modifier.weight(1f), shape = CircleShape) {
                                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text(tr("立即整理", "Sync Now", "今すぐ整理"))
                                }
                                OutlinedButton(onClick = onOpenBatterySettings, modifier = Modifier.weight(1f), shape = CircleShape) {
                                    Icon(Icons.Default.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text(tr("后台保活", "Battery", "省電力設定"))
                                }
                            }
                        }
                    }
                }

                // 1. Notifications & Auto-Capture (Google: Apps & Notifications)
                item {
                    GoogleSettingsSectionLabel(tr("通知与自动记账", "Notifications & Categories", "通知・カテゴリ"))
                    GroupedList {
                        SettingsNavRow(
                            icon = Icons.Default.Apps,
                            title = tr("管理通知来源", "Notification Sources", "通知ソース管理"),
                            subtitle = tr(
                                "已发现 ${uiState.notificationSources.size} 个应用 · 含中银香港、微信、支付宝等",
                                "${uiState.notificationSources.size} apps discovered · WeChat, Alipay, Banks",
                                "${uiState.notificationSources.size} 個のアプリを検出（銀行・電子マネー等）",
                            ),
                            position = ListItemPosition.Top,
                            onClick = { subRoute = SettingsSubRoute.NOTIFICATION_SOURCES },
                        )
                        SettingsNavRow(
                            icon = Icons.AutoMirrored.Filled.FactCheck,
                            title = tr("待确认账单", "Review Queue", "確認待ち明細"),
                            subtitle = if (reviewCount > 0) tr("$reviewCount 笔等待确认分类", "$reviewCount pending review", "$reviewCount 件が確認待ち")
                            else tr("全部自动账单均已确认", "All captured bills auto-confirmed by AI", "AI により全件自動確認済み"),
                            badgeText = if (reviewCount > 0) reviewCount.toString() else null,
                            position = ListItemPosition.Middle,
                            onClick = { subRoute = SettingsSubRoute.NEEDS_REVIEW },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Inbox,
                            title = tr("通知原文收件箱", "Raw Notification Inbox", "通知原文受信箱"),
                            subtitle = tr("查看原始通知 · 补记未识别金额条目", "Inspect raw messages & backfill amounts", "原文確認・未認識金額の手動補完"),
                            position = ListItemPosition.Middle,
                            onClick = { subRoute = SettingsSubRoute.RAW_NOTIFICATIONS },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Category,
                            title = tr("自定义收支分类", "Custom Categories", "カスタムカテゴリ"),
                            subtitle = tr(
                                "已创建 ${settings.customCategories.size} 个自定义分类 · 支持支出与收入",
                                "${settings.customCategories.size} custom categories created",
                                "カスタムカテゴリ ${settings.customCategories.size} 件（支出・収入対応）",
                            ),
                            position = ListItemPosition.Middle,
                            onClick = { subRoute = SettingsSubRoute.CUSTOM_CATEGORIES },
                        )
                        SettingsNavRow(
                            icon = Icons.AutoMirrored.Filled.Rule,
                            title = tr("自定义分类规则", "Category Rules", "自動分類ルール"),
                            subtitle = tr(
                                "已配置 ${book.customRules.size} 条规则（规则初判 · AI 终审）",
                                "${book.customRules.size} rules (Rules + AI review)",
                                "${book.customRules.size} 件のルール設定済み",
                            ),
                            position = ListItemPosition.Bottom,
                            onClick = { subRoute = SettingsSubRoute.CUSTOM_RULES },
                        )
                    }
                }

                // 2. Local AI Brain (Google: Google / Intelligence)
                item {
                    GoogleSettingsSectionLabel(tr("本地 AI 大脑", "Local AI Brain", "ローカル AI エンジン"))
                    GroupedList {
                        SettingsNavRow(
                            icon = Icons.Default.Memory,
                            title = tr("本地模型与自检", "Local Model & Diagnostics", "ローカルモデルと診断"),
                            subtitle = tr("当前：${LocalAiModel.byId(settings.localAiModelId).title}", "Active: ${LocalAiModel.byId(settings.localAiModelId).name}", "現在：${LocalAiModel.byId(settings.localAiModelId).name}"),
                            position = ListItemPosition.Top,
                            onClick = { subRoute = SettingsSubRoute.AI_MODEL },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.AutoAwesome,
                            title = tr("AI 推理工作台", "AI Reasoning Console", "AI 推論コンソール"),
                            subtitle = tr(
                                "已处理 ${uiState.brainTelemetry.totalProcessed} 笔 · 查看去重与拦截轨迹",
                                "${uiState.brainTelemetry.totalProcessed} processed · inspect dedup traces",
                                "${uiState.brainTelemetry.totalProcessed} 件処理済み · 重複排除ログ表示",
                            ),
                            position = ListItemPosition.Bottom,
                            onClick = { subRoute = SettingsSubRoute.AI_BRAIN_CONSOLE },
                        )
                    }
                }

                // 3. Display, Language, Theme & Currencies
                item {
                    GoogleSettingsSectionLabel(tr("语言、显示与币种", "Language, Display & FX", "言語・表示・為替"))
                    GroupedList {
                        val themeSummary = if (settings.useDynamicColor) {
                            "${settings.language.localizedLabel()} · ${settings.themeMode.localizedLabel()} · Material You"
                        } else {
                            "${settings.language.localizedLabel()} · ${settings.themeMode.localizedLabel()} · ${settings.themePalette.localizedLabel()}"
                        }
                        SettingsNavRow(
                            icon = Icons.Default.Palette,
                            title = tr("语言、外观与取色", "Language, Theme & Colors", "言語・外観とカラー"),
                            subtitle = themeSummary,
                            position = ListItemPosition.Top,
                            onClick = { subRoute = SettingsSubRoute.APPEARANCE },
                        )
                        SettingsSwitchRow(
                            icon = Icons.Default.VisibilityOff,
                            title = tr("摇一摇隐藏金额", "Shake to Mask Amounts", "振って金額を隠す"),
                            subtitle = tr("在公共场合轻晃手机快速遮罩敏感数字", "Shake device in public to mask balances", "人前でスマホを振って金額を隠します"),
                            checked = settings.shakeToHideAmounts,
                            position = ListItemPosition.Middle,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(shakeToHideAmounts = v) } },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.CurrencyExchange,
                            title = tr("多币种与实时汇率", "Currencies & Live FX", "多通貨・リアルタイム為替"),
                            subtitle = if (settings.autoCurrencyRates.isNotEmpty()) {
                                tr(
                                    "在线实时汇率已同步 · ${settings.autoCurrencyRates.size} 种外币",
                                    "Live FX synced · ${settings.autoCurrencyRates.size} currencies",
                                    "オンライン為替同期済 · ${settings.autoCurrencyRates.size} 通貨",
                                )
                            } else {
                                tr(
                                    "支持 22 种货币 · 开启自动联网换算",
                                    "22 currencies · Auto live FX conversion",
                                    "22 通貨対応 · 自動為替換算",
                                )
                            },
                            position = ListItemPosition.Bottom,
                            onClick = { subRoute = SettingsSubRoute.CURRENCY_RATES },
                        )
                    }
                }

                // 4. Security & Privacy
                item {
                    GoogleSettingsSectionLabel(tr("安全与隐私", "Security & Privacy", "セキュリティとプライバシー"))
                    GroupedList {
                        if (uiState.biometricAvailable) {
                            SettingsSwitchRow(
                                icon = Icons.Default.Fingerprint,
                                title = tr("指纹 / 面容解锁", "Biometric Unlock", "生体認証ロック解除"),
                                subtitle = tr("快速验证身份进入本地加密账本", "Verify identity to unlock encrypted vault", "生体認証で暗号化ボールトを素早く開く"),
                                checked = settings.biometricUnlockEnabled,
                                position = ListItemPosition.Top,
                                onCheckedChange = onToggleBiometric,
                            )
                        }
                        SettingsSwitchRow(
                            icon = Icons.Default.PhonelinkLock,
                            title = tr("切后台自动锁定", "Lock on Background", "バックグラウンド時ロック"),
                            subtitle = tr("离开应用后自动上锁（有待记账通知时自动顺延）", "Auto-lock when leaving app (deferred if queue pending)", "アプリを離れると自動ロック（未処理通知時は待機）"),
                            checked = settings.quickLockOnBackground,
                            position = if (uiState.biometricAvailable) ListItemPosition.Middle else ListItemPosition.Top,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(quickLockOnBackground = v) } },
                        )
                        SettingsSwitchRow(
                            icon = Icons.Default.Security,
                            title = tr("防截屏保护", "Screenshot Protection", "スクリーンショット防止"),
                            subtitle = tr("禁止系统截图与录屏暴露账单隐私", "Block screenshots & screen recording", "システム画面収録やスクショから保護"),
                            checked = !settings.allowScreenshots,
                            position = ListItemPosition.Middle,
                            onCheckedChange = { protect -> onUpdateSettings { it.copy(allowScreenshots = !protect) } },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Key,
                            title = tr("修改加密口令", "Change Passphrase", "パスコード変更"),
                            subtitle = tr("更新本地保险库主口令", "Update local vault master passphrase", "端末ボールトのパスコードを更新"),
                            position = ListItemPosition.Bottom,
                            onClick = { showChangePassDialog = true },
                        )
                    }
                }

                // 5. Storage & Backup
                item {
                    GoogleSettingsSectionLabel(tr("备份与数据导出", "Backup & Export", "バックアップと書き出し"))
                    GroupedList {
                        SettingsNavRow(
                            icon = Icons.Default.Cloud,
                            title = tr("云端加密同步（Web 端互通）", "Cloud E2EE Sync & Web UI", "クラウド暗号化同期・Web連携"),
                            subtitle = if (settings.cloudLastSyncedVersion > 0L) {
                                tr(
                                    "已加密同步 v${settings.cloudLastSyncedVersion} · ${settings.cloudVaultId}",
                                    "Synced E2EE v${settings.cloudLastSyncedVersion} · ${settings.cloudVaultId}",
                                    "同期済 v${settings.cloudLastSyncedVersion} · ${settings.cloudVaultId}",
                                )
                            } else {
                                tr(
                                    "连接自托管云端服务器，在浏览器与手机间端到端同步",
                                    "Sync E2EE ciphertext between Android and Web frontend",
                                    "サーバーとWebフロントエンド間でゼロ知識暗号化同期",
                                )
                            },
                            position = ListItemPosition.Top,
                            onClick = { subRoute = SettingsSubRoute.CLOUD_SYNC },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Download,
                            title = tr("导出统计与流水报表", "Export CSV & JSON Reports", "CSV・JSON レポート出力"),
                            subtitle = tr("保存 CSV 分类明细与 JSON 账本快照", "Save category CSV & ledger JSON snapshot", "分類別 CSV と台帳 JSON を保存"),
                            position = ListItemPosition.Middle,
                            onClick = {
                                runCatching { exportFolderPicker.launch(null) }
                                    .onFailure { onExportReportsToDownloads() }
                            },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Backup,
                            title = tr("导出加密备份文件", "Export Encrypted Backup", "暗号化バックアップ書き出し"),
                            subtitle = tr("使用独立口令加密 .json 备份（支持直存下载目录/另存为/分享）", "Encrypt .json backup with passphrase (Downloads / Save As / Share)", "パスコード付き暗号化ファイルを出力"),
                            position = ListItemPosition.Middle,
                            onClick = { showExportBackupDialog = true },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Restore,
                            title = tr("从备份文件恢复", "Restore from Backup", "バックアップから復元"),
                            subtitle = tr("导入加密备份恢复历史账本", "Import encrypted backup to restore history", "暗号化バックアップからデータを復元"),
                            position = ListItemPosition.Bottom,
                            onClick = {
                                runCatching { backupOpenPicker.launch(arrayOf("*/*")) }
                                    .onFailure { onNotifyBanner("当前系统未提供文件选择器，请先将备份放在下载目录或使用云同步恢复", true) }
                            },
                        )
                    }
                }

                // 6. System / Vault Actions
                item {
                    GoogleSettingsSectionLabel(tr("系统与保险库", "Vault Actions", "システムとボールト"))
                    GroupedList {
                        SettingsNavRow(
                            icon = Icons.Default.Lock,
                            title = tr("立即锁定账本", "Lock Vault Now", "今すぐロック"),
                            subtitle = tr("退出并需要重新验证才能查看", "Require verification to reopen", "閉じて再認証を要求します"),
                            position = ListItemPosition.Top,
                            onClick = onLockNow,
                        )
                        SettingsNavRow(
                            icon = Icons.Default.DeleteOutline,
                            title = tr("清空并重置本地数据", "Wipe & Reset Local Data", "ローカルデータを完全消去"),
                            subtitle = tr("删除全部本地流水、规则与 AI 记忆（不可恢复）", "Permanently delete entries, rules & AI memory", "全明細・ルール・AIメモリを完全削除（復元不可）"),
                            tint = MaterialTheme.colorScheme.error,
                            position = ListItemPosition.Bottom,
                            onClick = { showResetDialog = true },
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = tr(
                            "知账 ZhiZhang · 端侧本地 AI 与 AES-256-GCM 离线加密存储",
                            "ZhiZhang · On-Device Local AI & AES-256-GCM Encrypted Storage",
                            "知帳 ZhiZhang · 端末内ローカル AI & AES-256-GCM 暗号化保存",
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp),
                    )
                }
            }
        }
    }
    }

    if (showChangePassDialog) {
        var oldP by remember { mutableStateOf("") }
        var newP by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showChangePassDialog = false },
            title = { Text("修改加密口令") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = oldP, onValueChange = { oldP = it }, label = { Text("原口令") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                    OutlinedTextField(value = newP, onValueChange = { newP = it }, label = { Text("新口令（至少 6 位）") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onChangePassphrase(oldP, newP)
                    showChangePassDialog = false
                }) { Text("确认修改") }
            },
            dismissButton = { TextButton(onClick = { showChangePassDialog = false }) { Text("取消") } },
        )
    }

    if (showExportBackupDialog) {
        AlertDialog(
            onDismissRequest = { showExportBackupDialog = false },
            title = { Text("导出加密备份文件") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = exportBackupPassword,
                        onValueChange = { exportBackupPassword = it },
                        label = { Text("设置备份加密口令（至少 4 位）") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val pwd = exportBackupPassword
                                if (pwd.length < 4) {
                                    onNotifyBanner("备份口令至少需要 4 位", true)
                                    return@OutlinedButton
                                }
                                showExportBackupDialog = false
                                val stamp = java.time.LocalDate.now().toString()
                                runCatching { backupSavePicker.launch("zhizhang_backup_$stamp.json") }
                                    .onFailure {
                                        exportBackupPassword = ""
                                        onExportBackupToDownloads(pwd)
                                    }
                            },
                        ) {
                            Text("另存为")
                        }
                        OutlinedButton(
                            onClick = {
                                val pwd = exportBackupPassword
                                if (pwd.length < 4) {
                                    onNotifyBanner("备份口令至少需要 4 位", true)
                                    return@OutlinedButton
                                }
                                exportBackupPassword = ""
                                showExportBackupDialog = false
                                onExportBackupForShare(pwd) { file ->
                                    runCatching {
                                        val shareUri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            file,
                                        )
                                        val intent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/json"
                                            putExtra(Intent.EXTRA_STREAM, shareUri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(Intent.createChooser(intent, "分享加密备份文件"))
                                    }.onFailure {
                                        onExportBackupToDownloads(pwd)
                                    }
                                }
                            },
                        ) {
                            Text("分享")
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val pwd = exportBackupPassword
                    if (pwd.length < 4) {
                        onNotifyBanner("备份口令至少需要 4 位", true)
                        return@Button
                    }
                    exportBackupPassword = ""
                    showExportBackupDialog = false
                    onExportBackupToDownloads(pwd)
                }) { Text("保存到下载目录") }
            },
            dismissButton = {
                TextButton(onClick = { showExportBackupDialog = false }) { Text("取消") }
            },
        )
    }

    pendingImportBackupUri?.let { uri ->
        var pwd by rememberSaveable(uri.toString()) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingImportBackupUriStr = null },
            title = { Text("输入备份解密口令") },
            text = {
                OutlinedTextField(value = pwd, onValueChange = { pwd = it }, label = { Text("备份口令") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    onImportBackup(uri, pwd)
                    pendingImportBackupUriStr = null
                }) { Text("解密恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingImportBackupUriStr = null }) { Text("取消") } },
        )
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("确认清空并重置本地账本？") },
            text = { Text("将删除本地所有加密流水、预算、规则与 AI 对话记忆，此操作不可撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    showResetDialog = false
                    onResetVault()
                }) { Text("确认重置", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showResetDialog = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun GoogleSettingsSectionLabel(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp),
    )
}

@Composable
private fun SettingsLeadingIconBadge(
    icon: ImageVector,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Box(
        modifier = Modifier.size(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun SettingsNavRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    position: ListItemPosition,
    badgeText: String? = null,
    tint: Color? = null,
    onClick: () -> Unit,
) {
    val contentTint = tint ?: MaterialTheme.colorScheme.onSurface
    val iconTint = tint ?: MaterialTheme.colorScheme.onSurfaceVariant
    GroupedRow(position = position, onClick = onClick) {
        SettingsLeadingIconBadge(icon = icon, tint = iconTint)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = contentTint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (badgeText != null) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    position: ListItemPosition,
    onCheckedChange: (Boolean) -> Unit,
) {
    GroupedRow(position = position, onClick = { onCheckedChange(!checked) }) {
        SettingsLeadingIconBadge(icon = icon)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
