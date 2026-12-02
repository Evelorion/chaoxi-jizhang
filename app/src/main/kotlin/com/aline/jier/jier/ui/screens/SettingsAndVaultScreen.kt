package com.aline.jier.jier.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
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
    onExportBackup: (Uri, String) -> Unit,
    onImportBackup: (Uri, String?) -> Unit,
    isEncryptedBackupUri: (Uri) -> Boolean,
    onLockNow: () -> Unit,
    onResetVault: () -> Unit,
) {
    var subRoute by remember(initialSubRoute) { mutableStateOf(initialSubRoute) }
    var showChangePassDialog by remember { mutableStateOf(false) }
    var showResetDialog by remember { mutableStateOf(false) }
    var pendingExportBackupUri by remember { mutableStateOf<Uri?>(null) }
    var pendingImportBackupUri by remember { mutableStateOf<Uri?>(null) }
    val context = LocalContext.current
    val postNotifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val exportFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onExportReports(uri)
    }
    val backupSavePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) pendingExportBackupUri = uri
    }
    val backupOpenPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            if (isEncryptedBackupUri(uri)) {
                pendingImportBackupUri = uri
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
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                        Text(
                            text = "设置",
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
                                    text = "通知自动记账",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = when {
                                        !uiState.notificationAccessEnabled -> "需要授予通知读取权限才能自动记账"
                                        settings.autoCaptureEnabled ->
                                            "运行中 · 已抓 ${stats["capturedTotal"] ?: 0} 条 · 待处理 ${stats["pendingCount"] ?: 0}"
                                        else -> "已暂停自动入账"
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
                                text = "若点开后灰色或被系统拒绝（Android 13+ 受限设置）：先点下方「去解除受限」→ 点击应用详情右上角「⋮」→「允许受限设置」，再回来开「通知使用权」。",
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
                                    Text("开启通知权限")
                                }
                                OutlinedButton(
                                    onClick = onOpenAppDetails,
                                    modifier = Modifier.weight(1f),
                                    shape = CircleShape,
                                ) {
                                    Text("去解除受限")
                                }
                            } else {
                                FilledTonalButton(onClick = onSyncCapture, modifier = Modifier.weight(1f), shape = CircleShape) {
                                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("立即整理")
                                }
                                OutlinedButton(onClick = onOpenBatterySettings, modifier = Modifier.weight(1f), shape = CircleShape) {
                                    Icon(Icons.Default.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.size(4.dp))
                                    Text("后台保活")
                                }
                            }
                        }
                    }
                }

                // 1. Notifications & Auto-Capture (Google: Apps & Notifications)
                item {
                    GoogleSettingsSectionLabel("通知与自动记账")
                    GroupedList {
                        SettingsNavRow(
                            icon = Icons.Default.Apps,
                            title = "管理通知来源",
                            subtitle = "已发现 ${uiState.notificationSources.size} 个应用 · 含中银香港、微信、支付宝等",
                            position = ListItemPosition.Top,
                            onClick = { subRoute = SettingsSubRoute.NOTIFICATION_SOURCES },
                        )
                        SettingsNavRow(
                            icon = Icons.AutoMirrored.Filled.FactCheck,
                            title = "待确认账单",
                            subtitle = if (reviewCount > 0) "$reviewCount 笔等待确认分类" else "全部自动账单均已确认",
                            badgeText = if (reviewCount > 0) reviewCount.toString() else null,
                            position = ListItemPosition.Middle,
                            onClick = { subRoute = SettingsSubRoute.NEEDS_REVIEW },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Inbox,
                            title = "通知原文收件箱",
                            subtitle = "查看原始通知 · 补记未识别金额条目",
                            position = ListItemPosition.Middle,
                            onClick = { subRoute = SettingsSubRoute.RAW_NOTIFICATIONS },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Category,
                            title = "自定义收支分类",
                            subtitle = "已创建 ${settings.customCategories.size} 个自定义分类 · 支持支出与收入",
                            position = ListItemPosition.Middle,
                            onClick = { subRoute = SettingsSubRoute.CUSTOM_CATEGORIES },
                        )
                        SettingsNavRow(
                            icon = Icons.AutoMirrored.Filled.Rule,
                            title = "自定义分类规则",
                            subtitle = "已配置 ${book.customRules.size} 条规则（规则初判 · AI 终审）",
                            position = ListItemPosition.Bottom,
                            onClick = { subRoute = SettingsSubRoute.CUSTOM_RULES },
                        )
                    }
                }

                // 2. Local AI Brain (Google: Google / Intelligence)
                item {
                    GoogleSettingsSectionLabel("本地 AI 大脑")
                    GroupedList {
                        SettingsNavRow(
                            icon = Icons.Default.Memory,
                            title = "本地模型与自检",
                            subtitle = "当前：${LocalAiModel.byId(settings.localAiModelId).title}",
                            position = ListItemPosition.Top,
                            onClick = { subRoute = SettingsSubRoute.AI_MODEL },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.AutoAwesome,
                            title = "AI 推理工作台",
                            subtitle = "已处理 ${uiState.brainTelemetry.totalProcessed} 笔 · 查看去重与拦截轨迹",
                            position = ListItemPosition.Bottom,
                            onClick = { subRoute = SettingsSubRoute.AI_BRAIN_CONSOLE },
                        )
                    }
                }

                // 3. Display, Theme & Currencies (Google: Display & Wallpaper / Language & Region)
                item {
                    GoogleSettingsSectionLabel("显示、外观与币种")
                    GroupedList {
                        val themeSummary = if (settings.useDynamicColor) {
                            "${settings.themeMode.label} · Material You 动态取色"
                        } else {
                            "${settings.themeMode.label} · ${settings.themePalette.label}"
                        }
                        SettingsNavRow(
                            icon = Icons.Default.Palette,
                            title = "外观与动态取色",
                            subtitle = themeSummary,
                            position = ListItemPosition.Top,
                            onClick = { subRoute = SettingsSubRoute.APPEARANCE },
                        )
                        SettingsSwitchRow(
                            icon = Icons.Default.VisibilityOff,
                            title = "摇一摇隐藏金额",
                            subtitle = "在公共场合轻晃手机快速遮罩敏感数字",
                            checked = settings.shakeToHideAmounts,
                            position = ListItemPosition.Middle,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(shakeToHideAmounts = v) } },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.CurrencyExchange,
                            title = "多币种与实时汇率",
                            subtitle = if (settings.autoCurrencyRates.isNotEmpty()) {
                                "在线实时汇率已同步 · ${settings.autoCurrencyRates.size} 种外币"
                            } else {
                                "支持 22 种货币 · 开启自动联网换算"
                            },
                            position = ListItemPosition.Bottom,
                            onClick = { subRoute = SettingsSubRoute.CURRENCY_RATES },
                        )
                    }
                }

                // 4. Security & Privacy (Google: Security & Privacy)
                item {
                    GoogleSettingsSectionLabel("安全与隐私")
                    GroupedList {
                        if (uiState.biometricAvailable) {
                            SettingsSwitchRow(
                                icon = Icons.Default.Fingerprint,
                                title = "指纹 / 面容解锁",
                                subtitle = "快速验证身份进入本地加密账本",
                                checked = settings.biometricUnlockEnabled,
                                position = ListItemPosition.Top,
                                onCheckedChange = onToggleBiometric,
                            )
                        }
                        SettingsSwitchRow(
                            icon = Icons.Default.PhonelinkLock,
                            title = "切后台自动锁定",
                            subtitle = "离开应用后自动上锁（有待记账通知时自动顺延）",
                            checked = settings.quickLockOnBackground,
                            position = if (uiState.biometricAvailable) ListItemPosition.Middle else ListItemPosition.Top,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(quickLockOnBackground = v) } },
                        )
                        SettingsSwitchRow(
                            icon = Icons.Default.Security,
                            title = "防截屏保护",
                            subtitle = "禁止系统截图与录屏暴露账单隐私",
                            checked = !settings.allowScreenshots,
                            position = ListItemPosition.Middle,
                            onCheckedChange = { protect -> onUpdateSettings { it.copy(allowScreenshots = !protect) } },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Key,
                            title = "修改加密口令",
                            subtitle = "更新本地保险库主口令",
                            position = ListItemPosition.Bottom,
                            onClick = { showChangePassDialog = true },
                        )
                    }
                }

                // 5. Storage & Backup (Google: System / Storage & Backup)
                item {
                    GoogleSettingsSectionLabel("备份与数据导出")
                    GroupedList {
                        SettingsNavRow(
                            icon = Icons.Default.Download,
                            title = "导出统计与流水报表",
                            subtitle = "保存 CSV 分类明细与 JSON 账本快照",
                            position = ListItemPosition.Top,
                            onClick = { exportFolderPicker.launch(null) },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Backup,
                            title = "导出加密备份文件",
                            subtitle = "使用独立口令加密 .json 备份以便迁移",
                            position = ListItemPosition.Middle,
                            onClick = {
                                val stamp = java.time.LocalDate.now().toString()
                                backupSavePicker.launch("chaoxi_backup_$stamp.json")
                            },
                        )
                        SettingsNavRow(
                            icon = Icons.Default.Restore,
                            title = "从备份文件恢复",
                            subtitle = "导入加密备份恢复历史账本",
                            position = ListItemPosition.Bottom,
                            onClick = { backupOpenPicker.launch(arrayOf("application/json", "*/*")) },
                        )
                    }
                }

                // 6. System / Vault Actions (Google: Reset / Account actions at very bottom)
                item {
                    GoogleSettingsSectionLabel("系统与保险库")
                    GroupedList {
                        SettingsNavRow(
                            icon = Icons.Default.Lock,
                            title = "立即锁定账本",
                            subtitle = "退出并需要重新验证才能查看",
                            position = ListItemPosition.Top,
                            onClick = onLockNow,
                        )
                        SettingsNavRow(
                            icon = Icons.Default.DeleteOutline,
                            title = "清空并重置本地数据",
                            subtitle = "删除全部本地流水、规则与 AI 记忆（不可恢复）",
                            tint = MaterialTheme.colorScheme.error,
                            position = ListItemPosition.Bottom,
                            onClick = { showResetDialog = true },
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "Chaoxi Ledger · 端侧本地 AI 与 AES-256-GCM 离线加密存储",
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

    pendingExportBackupUri?.let { uri ->
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingExportBackupUri = null },
            title = { Text("设置备份加密口令") },
            text = {
                OutlinedTextField(value = pwd, onValueChange = { pwd = it }, label = { Text("至少 4 位备份口令") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    onExportBackup(uri, pwd)
                    pendingExportBackupUri = null
                }) { Text("导出") }
            },
            dismissButton = { TextButton(onClick = { pendingExportBackupUri = null }) { Text("取消") } },
        )
    }

    pendingImportBackupUri?.let { uri ->
        var pwd by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { pendingImportBackupUri = null },
            title = { Text("输入备份解密口令") },
            text = {
                OutlinedTextField(value = pwd, onValueChange = { pwd = it }, label = { Text("备份口令") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    onImportBackup(uri, pwd)
                    pendingImportBackupUri = null
                }) { Text("解密恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingImportBackupUri = null }) { Text("取消") } },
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
