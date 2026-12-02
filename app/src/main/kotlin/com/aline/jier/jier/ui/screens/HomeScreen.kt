package com.aline.jier.jier.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import com.aline.jier.jier.ai.LocalAiModel
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.tr
import com.aline.jier.jier.ui.ChaoxiUiState
import com.aline.jier.jier.ui.components.ChaoxiCard
import com.aline.jier.jier.ui.components.ChaoxiTab
import com.aline.jier.jier.ui.components.CleanTransactionRow
import com.aline.jier.jier.ui.components.GreetingHeader
import com.aline.jier.jier.ui.components.SectionHeader
import com.aline.jier.jier.ui.components.WavyMeter
import com.aline.jier.jier.ui.theme.LocalMaskAmounts
import com.aline.jier.jier.ui.theme.isAppInDarkTheme
import com.aline.jier.jier.ui.theme.tabular
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun HomeScreen(
    uiState: ChaoxiUiState,
    aiModelReady: Boolean,
    onToggleMask: () -> Unit,
    onSyncCapture: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenNeedsReview: () -> Unit,
    onOpenRawNotifications: () -> Unit,
    onOpenBrainConsole: () -> Unit,
    onOpenSpendMap: () -> Unit,
    onOpenVoiceAdd: () -> Unit,
    onOpenAskAi: () -> Unit,
    onOpenTab: (ChaoxiTab) -> Unit,
    onEntryClick: (LedgerEntry) -> Unit,
    onExplainAnomaly: (String, String) -> Unit,
) {
    val book = uiState.book
    val masked = LocalMaskAmounts.current
    val isDark = isAppInDarkTheme()
    val today = remember { LocalDate.now() }
    val ym = remember { YearMonth.from(today) }

    val monthEntries = remember(book.entries) {
        book.entries.filter { YearMonth.from(it.occurredLocalDateTime().toLocalDate()) == ym }
    }
    val monthExpenseCny = remember(monthEntries, book.settings) {
        monthEntries.filter { it.type == EntryType.expense }
            .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
    }
    val monthIncomeCny = remember(monthEntries, book.settings) {
        monthEntries.filter { it.type == EntryType.income }
            .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
    }
    val subLoadCny = remember(book.subscriptions, book.settings) {
        LedgerStatsEngine.subscriptionMonthlyLoad(book.subscriptions, book.settings)
    }
    val heroBudget = remember(book.budgets, monthEntries, book.settings) {
        LedgerStatsEngine.overallHeroBudget(book, today)
    }
    val burnRate = remember(monthEntries, book.budgets, book.settings) {
        LedgerStatsEngine.predictBurnRate(book, today)
    }
    val subRadar = remember(book.subscriptions, book.entries) {
        LedgerStatsEngine.subscriptionRadar(book, today)
    }
    val anomalies = remember(book.entries, book.settings) {
        LedgerStatsEngine.detectAnomalies(book, today)
    }
    val foreignNote = remember(monthEntries, book.settings, masked) {
        Currencies.foreignCurrencyNote(monthEntries, book.settings, masked = masked)
    }

    val reviewCount = remember(book.entries) { book.entries.count { it.needsReview } }
    val todayAiCount = remember(book.entries) {
        book.entries.count {
            it.isAiTagged && it.occurredLocalDateTime().toLocalDate() == today
        }
    }
    val pendingBacklog = uiState.captureStats["pendingCount"] ?: 0

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            val aiPill = if (aiModelReady) {
                tr("✨ 本地千问自动确认", "✨ Qwen Auto-Confirm", "✨ Qwen 自動確認")
            } else {
                tr("⚡ 本地规则引擎守护", "⚡ Local Rule Engine", "⚡ ローカルルール保護")
            }
            val fxPill = if (book.settings.autoCurrencyRates.isNotEmpty()) {
                tr(" · 实时汇率已同步", " · Live FX Synced", " · 為替レート同期済")
            } else ""
            val countPill = if (monthEntries.isNotEmpty()) {
                tr(" · 本月 ${monthEntries.size} 笔", " · ${monthEntries.size} this mo", " · 今月 ${monthEntries.size} 件")
            } else ""
            val statusLine = "$aiPill$fxPill$countPill"
            GreetingHeader(
                userName = book.settings.userName,
                pendingCount = pendingBacklog + reviewCount,
                onSyncClick = onSyncCapture,
                onSettingsClick = onOpenSettings,
                isSyncing = uiState.isSyncingCapture,
                aiStatusText = statusLine,
                onAiPillClick = onOpenBrainConsole,
            )
        }

        // Creative Tidal Aurora Gradient Hero Balance & Budget Card
        item {
            var expanded by rememberSaveable { mutableStateOf(false) }
            val chevronAngle by animateFloatAsState(
                targetValue = if (expanded) 180f else 0f,
                animationSpec = spring(stiffness = Spring.StiffnessMedium),
                label = "heroChevron",
            )
            val isBudgetOver = heroBudget != null && (heroBudget.limit - heroBudget.spent) < 0.0
            val heroStart = if (isBudgetOver) Color(0xFFB3261E) else MaterialTheme.colorScheme.primary
            val heroMid = if (isBudgetOver) Color(0xFF931E18) else MaterialTheme.colorScheme.secondary
            val heroEnd = if (isBudgetOver) Color(0xFF6B1513) else MaterialTheme.colorScheme.tertiary
            val heroContent = Color.White

            val auroraTransition = rememberInfiniteTransition(label = "heroAurora")
            val wavePhase by auroraTransition.animateFloat(
                initialValue = 0f,
                targetValue = (2f * PI).toFloat(),
                animationSpec = infiniteRepeatable(tween(7200, easing = LinearEasing)),
                label = "wavePhase",
            )
            val orbFloat by auroraTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(4200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                label = "orbFloat",
            )

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(
                        elevation = 10.dp,
                        shape = RoundedCornerShape(28.dp),
                        ambientColor = heroStart.copy(alpha = 0.28f),
                        spotColor = heroStart.copy(alpha = 0.28f),
                    )
                    .clip(RoundedCornerShape(28.dp))
                    .clickable { expanded = !expanded },
                shape = RoundedCornerShape(28.dp),
                color = Color.Transparent,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Brush.linearGradient(listOf(heroStart, heroMid, heroEnd)))
                ) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        // Drifting ambient light orbs
                        drawCircle(
                            color = Color.White.copy(alpha = 0.10f),
                            radius = size.width * 0.34f,
                            center = Offset(
                                x = size.width * (0.90f - 0.04f * orbFloat),
                                y = size.height * (0.12f + 0.05f * orbFloat),
                            ),
                        )
                        drawCircle(
                            color = Color.White.copy(alpha = 0.06f),
                            radius = size.width * 0.22f,
                            center = Offset(
                                x = size.width * (0.10f + 0.05f * orbFloat),
                                y = size.height * (0.92f - 0.04f * orbFloat),
                            ),
                        )
                        // Subtle animated tidal wave ribbon along card backdrop
                        val wavePath = Path()
                        val baseY = size.height * 0.72f
                        val amp = size.height * 0.055f
                        wavePath.moveTo(0f, size.height)
                        val steps = 28
                        for (i in 0..steps) {
                            val ratio = i.toFloat() / steps
                            val x = ratio * size.width
                            val y = baseY + sin(ratio * 2.2f * PI.toFloat() + wavePhase) * amp +
                                cos(ratio * 1.3f * PI.toFloat() - wavePhase * 0.6f) * (amp * 0.45f)
                            wavePath.lineTo(x, y)
                        }
                        wavePath.lineTo(size.width, size.height)
                        wavePath.close()
                        drawPath(wavePath, color = Color.White.copy(alpha = 0.065f))
                    }
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = Color.White.copy(alpha = 0.18f),
                            ) {
                                Text(
                                    text = when {
                                        heroBudget == null -> tr("${ym.monthValue}月净结余", "Month Net Balance", "今月の純残高")
                                        isBudgetOver -> tr("${heroBudget.name} · 已超支", "${heroBudget.name} · Over", "${heroBudget.name} · 超過")
                                        else -> tr("${heroBudget.name} · 剩余可用", "${heroBudget.name} · Left", "${heroBudget.name} · 残高")
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = heroContent,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    shape = CircleShape,
                                    color = Color.White.copy(alpha = 0.16f),
                                ) {
                                    Text(
                                        text = if (todayAiCount > 0) {
                                            tr("今日 AI $todayAiCount 笔", "AI $todayAiCount today", "本日AI ${todayAiCount}件")
                                        } else {
                                            tr("CNY 综合折算", "CNY Total", "CNY 換算合計")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = heroContent.copy(alpha = 0.92f),
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                    )
                                }
                                Surface(
                                    shape = CircleShape,
                                    color = Color.White.copy(alpha = 0.20f),
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable(onClick = onToggleMask),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (masked) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = "显示或隐藏金额",
                                            tint = heroContent,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // Genuine signed balance/budget remaining with smooth rolling animation!
                        val targetHeroAmount = if (heroBudget != null) {
                            heroBudget.limit - heroBudget.spent
                        } else {
                            monthIncomeCny - monthExpenseCny
                        }
                        val animatedHeroAmount by animateFloatAsState(
                            targetValue = targetHeroAmount.toFloat(),
                            animationSpec = tween(durationMillis = 620, easing = FastOutSlowInEasing),
                            label = "heroCounter",
                        )
                        Text(
                            text = Currencies.cny.format(
                                amount = animatedHeroAmount.toDouble(),
                                signed = heroBudget == null || targetHeroAmount < 0.0,
                                masked = masked,
                            ),
                            style = MaterialTheme.typography.displaySmall.tabular(),
                            color = heroContent,
                            fontWeight = FontWeight.Bold,
                        )

                        Spacer(Modifier.height(10.dp))

                        if (heroBudget != null) {
                            val frac = (heroBudget.spent / heroBudget.limit.coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)
                            WavyMeter(
                                fraction = frac,
                                color = heroContent,
                                trackColor = heroContent.copy(alpha = 0.26f),
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = tr(
                                        "剩余 ${heroBudget.daysLeft} 天 · 已用 ${Currencies.cny.format(heroBudget.spent, masked = masked)} / ${Currencies.cny.format(heroBudget.limit, masked = masked)}",
                                        "${heroBudget.daysLeft}d left · ${Currencies.cny.format(heroBudget.spent, masked = masked)} / ${Currencies.cny.format(heroBudget.limit, masked = masked)}",
                                        "残り ${heroBudget.daysLeft} 日 · ${Currencies.cny.format(heroBudget.spent, masked = masked)} / ${Currencies.cny.format(heroBudget.limit, masked = masked)}",
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = heroContent.copy(alpha = 0.88f),
                                )
                                Icon(
                                    imageVector = Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = heroContent,
                                    modifier = Modifier.size(20.dp).rotate(chevronAngle),
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Surface(shape = CircleShape, color = Color.White.copy(alpha = 0.16f)) {
                                        Text(
                                            text = "${tr("支出", "Out", "支出")} ${Currencies.cny.format(monthExpenseCny, masked = masked)}",
                                            style = MaterialTheme.typography.labelMedium.tabular(),
                                            color = heroContent,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                    Surface(shape = CircleShape, color = Color.White.copy(alpha = 0.16f)) {
                                        Text(
                                            text = "${tr("收入", "In", "収入")} ${Currencies.cny.format(monthIncomeCny, masked = masked)}",
                                            style = MaterialTheme.typography.labelMedium.tabular(),
                                            color = heroContent,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = Icons.Default.ExpandMore,
                                    contentDescription = null,
                                    tint = heroContent,
                                    modifier = Modifier.size(20.dp).rotate(chevronAngle),
                                )
                            }
                        }

                        if (foreignNote.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = foreignNote,
                                style = MaterialTheme.typography.labelSmall,
                                color = heroContent.copy(alpha = 0.84f),
                            )
                        }

                        AnimatedVisibility(
                            visible = expanded,
                            enter = expandVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeIn(),
                            exit = shrinkVertically(spring(stiffness = Spring.StiffnessMediumLow)) + fadeOut(),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = Color.White.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(tr("本月收入", "Month Income", "今月の収入"), style = MaterialTheme.typography.bodySmall, color = heroContent.copy(alpha = 0.86f))
                                        Text(Currencies.cny.format(monthIncomeCny, masked = masked), style = MaterialTheme.typography.bodyMedium.tabular(), color = heroContent, fontWeight = FontWeight.SemiBold)
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(tr("本月支出", "Month Spend", "今月の支出"), style = MaterialTheme.typography.bodySmall, color = heroContent.copy(alpha = 0.86f))
                                        Text(Currencies.cny.format(monthExpenseCny, masked = masked), style = MaterialTheme.typography.bodyMedium.tabular(), color = heroContent, fontWeight = FontWeight.SemiBold)
                                    }
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text(tr("固定订阅月压", "Subscriptions", "サブスク月額"), style = MaterialTheme.typography.bodySmall, color = heroContent.copy(alpha = 0.86f))
                                        Text(Currencies.cny.format(subLoadCny, masked = masked), style = MaterialTheme.typography.bodyMedium.tabular(), color = heroContent, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(14.dp))

                        // Inner Safe-to-Spend / Overrun Pill Footer
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onOpenTab(ChaoxiTab.Plan) },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(
                                        text = if (isBudgetOver) {
                                            tr("预算已超支，剩余天数暂无可用额度", "Over budget for remaining days", "予算超過のため残り日数の余裕がありません")
                                        } else {
                                            tr("每日安全消费额度", "Safe Daily Allowance", "1日の安全支出目安")
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isBudgetOver) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    val dailyVal = if (heroBudget != null) {
                                        (heroBudget.limit - heroBudget.spent) / heroBudget.daysLeft.coerceAtLeast(1)
                                    } else {
                                        burnRate.safePerDayRemaining
                                    }
                                    Text(
                                        text = "${Currencies.cny.format(dailyVal, signed = dailyVal < 0.0, masked = masked)} / ${tr("天", "day", "日")}",
                                        style = MaterialTheme.typography.titleMedium.tabular(),
                                        fontWeight = FontWeight.Bold,
                                        color = if (dailyVal < 0.0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Unified Clean 4-Action Dock Strip + Slim 2-Tile Insights/Brain Summary Row
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp),
                ) {
                    QuickActionTile(
                        icon = Icons.Default.Mic,
                        label = tr("语音速记", "Voice", "音声入力"),
                        accent = MaterialTheme.colorScheme.primary,
                        onClick = onOpenVoiceAdd,
                        modifier = Modifier.weight(1f),
                    )
                    QuickActionTile(
                        icon = Icons.Default.AutoAwesome,
                        label = tr("问 AI", "Ask AI", "AIに聞く"),
                        accent = Color(0xFF7C3AED),
                        onClick = onOpenAskAi,
                        modifier = Modifier.weight(1f),
                    )
                    QuickActionTile(
                        icon = Icons.Default.LocationOn,
                        label = tr("消费地图", "Map", "マップ"),
                        accent = Color(0xFF0D9488),
                        onClick = onOpenSpendMap,
                        modifier = Modifier.weight(1f),
                    )
                    if (reviewCount > 0) {
                        QuickActionTile(
                            icon = Icons.Default.PendingActions,
                            label = tr("待审 $reviewCount", "Review $reviewCount", "要確認 $reviewCount"),
                            accent = MaterialTheme.colorScheme.error,
                            onClick = onOpenNeedsReview,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        QuickActionTile(
                            icon = Icons.Default.NotificationsActive,
                            label = tr("通知原文", "Inbox", "通知ログ"),
                            accent = Color(0xFFD97706),
                            onClick = onOpenRawNotifications,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // Compact 2-Column Row: Predictive Pace + Local AI Brain Status (saves vertical bloat!)
        item {
            val activeModel = LocalAiModel.byId(book.settings.localAiModelId)
            val telemetry = uiState.brainTelemetry
            val latestTrace = telemetry.recentTraces.firstOrNull()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                ChaoxiCard(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = 14.dp,
                    onClick = { onOpenTab(ChaoxiTab.Insights) },
                ) {
                    Text(tr("本月预计支出", "Projected Spend", "今月予測支出"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = Currencies.cny.format(burnRate.projectedMonthTotal, masked = masked),
                        style = MaterialTheme.typography.titleMedium.tabular(),
                        fontWeight = FontWeight.Bold,
                        color = if (burnRate.overBudget) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = if (burnRate.overBudget) {
                            tr("按当前节奏将超支", "Pace exceeds budget", "現在のペースで超過予測")
                        } else {
                            "${tr("日均", "Avg", "日平均")} ${Currencies.cny.format(burnRate.dailyAverage, masked = masked)}"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                ChaoxiCard(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(20.dp),
                    contentPadding = 14.dp,
                    onClick = onOpenBrainConsole,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(tr("AI 大脑", "AI Brain", "AIエンジン"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Surface(
                            shape = CircleShape,
                            color = if (aiModelReady) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                text = if (aiModelReady) tr("就绪", "Ready", "準備完了") else tr("待机", "Standby", "待機中"),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (aiModelReady) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = activeModel.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = latestTrace?.let { "${it.merchant}·${it.categoryName}" }
                            ?: tr("已整理 ${telemetry.totalProcessed} 笔通知", "${telemetry.totalProcessed} captured", "通知 ${telemetry.totalProcessed} 件処理済"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Slim Single-Row Anomaly Strip (clickable to inspect/ask AI — no giant box!)
        if (anomalies.isNotEmpty()) {
            item {
                val first = anomalies.first()
                val explanation = uiState.anomalyExplanations[first.entry.id]
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { onEntryClick(first.entry) },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Default.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = first.summary,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (explanation != null) {
                                Text(explanation, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (explanation == null) {
                            Text(
                                text = "问千问 →",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { onExplainAnomaly(first.entry.id, first.summary) },
                            )
                        }
                    }
                }
            }
        }

        // Recent Transactions inside one crisp unified white card
        item {
            SectionHeader(
                title = tr("最近流水", "Recent Activity", "最近の履歴"),
                actionLabel = if (book.entries.isNotEmpty()) tr("全部 ${book.entries.size} 笔", "All ${book.entries.size}", "すべて (${book.entries.size})") else null,
                onAction = { onOpenTab(ChaoxiTab.Transactions) },
            )
            Spacer(Modifier.height(8.dp))
            val recent = remember(book.entries) {
                book.entries.sortedByDescending { it.occurredAt }.take(5)
            }
            if (recent.isEmpty()) {
                ChaoxiCard(shape = RoundedCornerShape(22.dp), contentPadding = 22.dp) {
                    Text(tr("还没有记账流水", "No Transactions Yet", "まだ記録がありません"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        tr(
                            "点右下角「+」快速记一笔，或在设置里开启「通知自动记账」。",
                            "Tap '+' below to add an entry, or enable Auto Capture in Settings.",
                            "右下の「+」で素早く記録するか、設定から自動記帳を有効にしてください。",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.45f)),
                ) {
                    Column {
                        recent.forEachIndexed { index, entry ->
                            if (index > 0) {
                                HorizontalDivider(
                                    thickness = 0.6.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.35f),
                                    modifier = Modifier.padding(start = 70.dp, end = 16.dp),
                                )
                            }
                            CleanTransactionRow(
                                entry = entry,
                                masked = masked,
                                onClick = { onEntryClick(entry) },
                                showDate = true,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickActionTile(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                modifier = Modifier.size(19.dp),
                tint = accent,
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
