package com.aline.jier.jier.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.Savings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.AssetAccount
import com.aline.jier.jier.model.BudgetEnvelope
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerPeriod
import com.aline.jier.jier.model.PaymentChannel
import com.aline.jier.jier.model.RecurringPlan
import com.aline.jier.jier.model.SavingsGoal
import com.aline.jier.jier.model.parseIsoLocal
import com.aline.jier.jier.ui.components.ChaoxiCard
import com.aline.jier.jier.ui.components.ChaoxiFilterPill as FilterPill
import com.aline.jier.jier.ui.components.WavyMeter
import com.aline.jier.jier.ui.theme.LocalMaskAmounts
import com.aline.jier.jier.ui.theme.isAppInDarkTheme
import com.aline.jier.jier.ui.theme.tabular
import com.aline.jier.jier.model.tr
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

private enum class PlanSection(val label: String, val icon: ImageVector) {
    BUDGETS("预算信封", Icons.Default.Savings),
    GOALS("储蓄目标", Icons.Default.Flag),
    SUBSCRIPTIONS("周期订阅", Icons.Default.Autorenew),
    PERIODS("账期集合", Icons.Default.CalendarMonth),
    ACCOUNTS("资产账户", Icons.Default.AccountBalanceWallet),
}

@Composable
private fun PlanSection.localizedLabel(): String = when (this) {
    PlanSection.BUDGETS -> tr("预算信封", "Budgets", "予算枠")
    PlanSection.GOALS -> tr("储蓄目标", "Goals", "貯蓄目標")
    PlanSection.SUBSCRIPTIONS -> tr("周期订阅", "Subscriptions", "サブスク")
    PlanSection.PERIODS -> tr("账期集合", "Periods", "期間まとめ")
    PlanSection.ACCOUNTS -> tr("资产账户", "Accounts", "口座資産")
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun PlanScreen(
    book: LedgerBook,
    onUpsertBudget: (BudgetEnvelope) -> Unit,
    onDeleteBudget: (String) -> Unit,
    onUpsertGoal: (SavingsGoal) -> Unit,
    onAddToGoal: (String, Double) -> Unit,
    onDeleteGoal: (String) -> Unit,
    onUpsertSubscription: (RecurringPlan) -> Unit,
    onDeleteSubscription: (String) -> Unit,
    onUpsertPeriod: (LedgerPeriod) -> Boolean,
    onDeletePeriod: (String) -> Unit,
    onUpsertAccount: (AssetAccount) -> Unit,
    onDeleteAccount: (String) -> Unit,
) {
    val masked = LocalMaskAmounts.current
    val isDark = isAppInDarkTheme()
    var section by rememberSaveable { mutableStateOf(PlanSection.BUDGETS) }

    var showBudgetSheet by remember { mutableStateOf(false) }
    var editingBudget by remember { mutableStateOf<BudgetEnvelope?>(null) }

    var showGoalSheet by remember { mutableStateOf(false) }
    var editingGoal by remember { mutableStateOf<SavingsGoal?>(null) }
    var depositGoal by remember { mutableStateOf<SavingsGoal?>(null) }

    var showSubSheet by remember { mutableStateOf(false) }
    var editingSub by remember { mutableStateOf<RecurringPlan?>(null) }

    var showPeriodSheet by remember { mutableStateOf(false) }
    var editingPeriod by remember { mutableStateOf<LedgerPeriod?>(null) }

    var showAccountSheet by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<AssetAccount?>(null) }

    fun openCreateForCurrentSection() {
        when (section) {
            PlanSection.BUDGETS -> { editingBudget = null; showBudgetSheet = true }
            PlanSection.GOALS -> { editingGoal = null; showGoalSheet = true }
            PlanSection.SUBSCRIPTIONS -> { editingSub = null; showSubSheet = true }
            PlanSection.PERIODS -> { editingPeriod = null; showPeriodSheet = true }
            PlanSection.ACCOUNTS -> { editingAccount = null; showAccountSheet = true }
        }
    }

    val ym = remember { YearMonth.now() }
    val monthExpenses = remember(book.entries) {
        book.entries.filter {
            it.type == EntryType.expense && YearMonth.from(it.occurredLocalDateTime().toLocalDate()) == ym
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(tr("计划与集合", "Plan & Budgets", "予算と計画"), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = tr("预算控制 · 储蓄目标 · 周期订阅 · 账期集合", "Budgets · Goals · Subscriptions · Periods", "予算管理・貯蓄目標・サブスク・期間"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Button(
                    onClick = ::openCreateForCurrentSection,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(tr("创建", "New", "作成"))
                }
            }
        }

        // Sleek Tonal Segmented Pill Bar
        item {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.4f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PlanSection.entries.forEach { s ->
                        val active = section == s
                        Surface(
                            onClick = { section = s },
                            shape = RoundedCornerShape(14.dp),
                            color = if (active) MaterialTheme.colorScheme.surfaceContainerLowest else Color.Transparent,
                            shadowElevation = if (active) 2.dp else 0.dp,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = s.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = s.localizedLabel(),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }

        when (section) {
            PlanSection.BUDGETS -> {
                if (book.budgets.isEmpty()) {
                    item {
                        EmptyPlanCard(
                            icon = Icons.Default.Savings,
                            title = "尚未创建预算信封",
                            subtitle = "添加月度总预算或餐饮/购物分类预算后，首页将为你实时计算每日安全额度。",
                            ctaLabel = "创建预算",
                            onCta = ::openCreateForCurrentSection,
                        )
                    }
                } else {
                    items(book.budgets.size) { idx ->
                        val b = book.budgets[idx]
                        val cat = AppCategories.byId(b.categoryId)
                        val spent = if (b.isOverall) {
                            monthExpenses.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                        } else {
                            monthExpenses.filter { it.categoryId == b.categoryId }
                                .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                        }
                        val frac = if (b.limitAmount > 0) (spent / b.limitAmount).toFloat().coerceIn(0f, 1f) else 0f
                        val pct = if (b.limitAmount > 0) ((spent / b.limitAmount) * 100).toInt() else 0
                        val remaining = b.limitAmount - spent
                        val accent = if (b.isOverall) MaterialTheme.colorScheme.primary else Color(cat.colorHex)

                        ChaoxiCard(
                            shape = RoundedCornerShape(22.dp),
                            onClick = { editingBudget = b; showBudgetSheet = true },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(accent.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(if (b.isOverall) "🌟" else cat.emoji, fontSize = 18.sp)
                                    }
                                    Column {
                                        Text(
                                            text = b.name.ifBlank { if (b.isOverall) "月度总预算" else cat.name },
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = if (b.isOverall) "全分类汇总追踪" else "${cat.name} · 月度上限",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Surface(
                                        shape = CircleShape,
                                        color = if (remaining < 0) MaterialTheme.colorScheme.errorContainer else accent.copy(alpha = 0.12f),
                                    ) {
                                        Text(
                                            text = "已用 $pct%",
                                            style = MaterialTheme.typography.labelSmall.tabular(),
                                            color = if (remaining < 0) MaterialTheme.colorScheme.onErrorContainer else accent,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                    IconButton(onClick = { onDeleteBudget(b.id) }, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "${Currencies.cny.format(spent, masked = masked)} / ${Currencies.cny.format(b.limitAmount, masked = masked)}",
                                style = MaterialTheme.typography.titleLarge.tabular(),
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(8.dp))
                            WavyMeter(
                                fraction = frac,
                                color = if (remaining < 0) MaterialTheme.colorScheme.error else accent,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = if (remaining >= 0) "还剩 ${Currencies.cny.format(remaining, masked = masked)}"
                                else "已超支 ${Currencies.cny.format(-remaining, masked = masked)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (remaining < 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            PlanSection.GOALS -> {
                if (book.goals.isEmpty()) {
                    item {
                        EmptyPlanCard(
                            icon = Icons.Default.Flag,
                            title = "尚未设定储蓄目标",
                            subtitle = "无论是备用金、数码心愿还是旅行基金，设置目标金额后可随时存入并追踪完成率。",
                            ctaLabel = "创建目标",
                            onCta = ::openCreateForCurrentSection,
                        )
                    }
                } else {
                    items(book.goals.size) { idx ->
                        val g = book.goals[idx]
                        val frac = if (g.targetAmount > 0) (g.currentAmount / g.targetAmount).toFloat().coerceIn(0f, 1f) else 0f
                        ChaoxiCard(
                            shape = RoundedCornerShape(22.dp),
                            onClick = { editingGoal = g; showGoalSheet = true },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("🎯", fontSize = 18.sp)
                                    }
                                    Text(g.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    FilledTonalButton(
                                        onClick = { depositGoal = g },
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                        modifier = Modifier.height(32.dp),
                                    ) {
                                        Text("存入", style = MaterialTheme.typography.labelMedium)
                                    }
                                    IconButton(onClick = { onDeleteGoal(g.id) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = "${Currencies.cny.format(g.currentAmount, masked = masked)} / ${Currencies.cny.format(g.targetAmount, masked = masked)}（${(frac * 100).toInt()}%）",
                                style = MaterialTheme.typography.titleMedium.tabular(),
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(8.dp))
                            WavyMeter(
                                fraction = frac,
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            )
                        }
                    }
                }
            }

            PlanSection.SUBSCRIPTIONS -> {
                val monthlyLoad = LedgerStatsEngine.subscriptionMonthlyLoad(book.subscriptions, book.settings)
                item {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = Color.Transparent,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.linearGradient(
                                        listOf(MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.tertiary)
                                    )
                                )
                                .padding(18.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    "固定订阅月均负荷",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.86f),
                                )
                                Text(
                                    text = Currencies.cny.format(monthlyLoad, masked = masked),
                                    style = MaterialTheme.typography.headlineMedium.tabular(),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
                if (book.subscriptions.isEmpty()) {
                    item {
                        EmptyPlanCard(
                            icon = Icons.Default.Autorenew,
                            title = "暂无周期订阅",
                            subtitle = "添加会员、云盘或房租等固定周期扣款，首页订阅雷达会自动提前提醒。",
                            ctaLabel = "添加订阅",
                            onCta = ::openCreateForCurrentSection,
                        )
                    }
                } else {
                    items(book.subscriptions.size) { idx ->
                        val s = book.subscriptions[idx]
                        val cat = AppCategories.byId(s.categoryId)
                        ChaoxiCard(
                            shape = RoundedCornerShape(20.dp),
                            onClick = { editingSub = s; showSubSheet = true },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(Color(cat.colorHex).copy(alpha = 0.14f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(cat.emoji, fontSize = 18.sp)
                                    }
                                    Column {
                                        Text(s.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            "每月 ${s.billingDay} 日 · 每 ${s.cycleMonths} 个月一次 · ${if (s.active) "生效中" else "已暂停"}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        Currencies.of(s.currency).format(s.amount, masked = masked),
                                        style = MaterialTheme.typography.titleMedium.tabular(),
                                        fontWeight = FontWeight.Bold,
                                    )
                                    IconButton(onClick = { onDeleteSubscription(s.id) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            PlanSection.PERIODS -> {
                if (book.periods.isEmpty()) {
                    item {
                        EmptyPlanCard(
                            icon = Icons.Default.CalendarMonth,
                            title = "尚未创建账期集合",
                            subtitle = "用「账期集合」把旅行、出差、装修或春节假期收支集中成一本独立专账。",
                            ctaLabel = "创建集合",
                            onCta = ::openCreateForCurrentSection,
                        )
                    }
                } else {
                    items(book.periods.size) { idx ->
                        val p = book.periods[idx]
                        val start = parseIsoLocal(p.startAt)
                        val end = parseIsoLocal(p.endAt)
                        val matching = book.entries.filter {
                            val dt = it.occurredLocalDateTime()
                            !dt.isBefore(start) && !dt.isAfter(end)
                        }
                        val spent = matching.filter { it.type == EntryType.expense }
                            .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                        val inc = matching.filter { it.type == EntryType.income }
                            .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }

                        ChaoxiCard(
                            shape = RoundedCornerShape(22.dp),
                            onClick = { editingPeriod = p; showPeriodSheet = true },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(RoundedCornerShape(13.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(Icons.Default.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                                    }
                                    Column {
                                        Text(p.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text(
                                            "${start.toLocalDate()} 至 ${end.toLocalDate()}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Text(
                                        text = "${matching.size} 笔",
                                        style = MaterialTheme.typography.labelSmall.tabular(),
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                                    )
                                }
                                IconButton(onClick = { onDeletePeriod(p.id) }, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                Text(
                                    text = "集合支出 ${Currencies.cny.format(spent, masked = masked)}",
                                    style = MaterialTheme.typography.titleMedium.tabular(),
                                    fontWeight = FontWeight.Bold,
                                )
                                if (inc > 0) {
                                    Text(
                                        text = "收入 ${Currencies.cny.format(inc, masked = masked)}",
                                        style = MaterialTheme.typography.bodySmall.tabular(),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.align(Alignment.CenterVertically),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            PlanSection.ACCOUNTS -> {
                if (book.assetAccounts.isEmpty()) {
                    item {
                        EmptyPlanCard(
                            icon = Icons.Default.AccountBalanceWallet,
                            title = "暂无资产账户",
                            subtitle = "添加银行卡、微信或支付宝初始余额，系统会按渠道流水实时计算当前余额。",
                            ctaLabel = "添加账户",
                            onCta = ::openCreateForCurrentSection,
                        )
                    }
                } else {
                    items(book.assetAccounts.size) { idx ->
                        val acc = book.assetAccounts[idx]
                        val delta = book.entries.filter { it.channel == acc.channel }.sumOf { e ->
                            val cny = Currencies.entryAmountInCny(e, book.settings) ?: 0.0
                            when (e.type) {
                                EntryType.income -> cny
                                EntryType.expense -> -cny
                                EntryType.transfer -> 0.0
                            }
                        }
                        val currentBalance = acc.initialBalance + delta
                        ChaoxiCard(
                            shape = RoundedCornerShape(20.dp),
                            onClick = { editingAccount = acc; showAccountSheet = true },
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("💳", fontSize = 18.sp)
                                    }
                                    Column {
                                        Text(acc.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        Text("关联渠道：${acc.channel.label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        Currencies.cny.format(currentBalance, masked = masked),
                                        style = MaterialTheme.typography.titleLarge.tabular(),
                                        fontWeight = FontWeight.Bold,
                                    )
                                    IconButton(onClick = { onDeleteAccount(acc.id) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Default.Delete, contentDescription = "删除", modifier = Modifier.size(17.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ── Polished Bottom Sheets for Creating & Editing Collections / Plans ─────────

    if (showBudgetSheet) {
        var name by remember { mutableStateOf(editingBudget?.name.orEmpty()) }
        var limitStr by remember { mutableStateOf(editingBudget?.limitAmount?.takeIf { it > 0 }?.toString().orEmpty()) }
        var catId by remember { mutableStateOf(editingBudget?.categoryId ?: "food") }
        var isOverall by remember { mutableStateOf(editingBudget?.isOverall ?: true) }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = { showBudgetSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SheetTitleHeader(
                    icon = Icons.Default.Savings,
                    title = if (editingBudget == null) "创建预算信封" else "编辑预算信封",
                    subtitle = "设定每月消费红线，超支前主动提醒",
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("设为月度总预算", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("开启后将在首页主卡计算每日安全额度", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = isOverall, onCheckedChange = { isOverall = it })
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("预算名称") },
                    placeholder = { Text(if (isOverall) "例如：12月生活总预算" else "例如：餐饮控制") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = limitStr,
                    onValueChange = { limitStr = it },
                    label = { Text("月度限额 (CNY)") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("1500", "3000", "5000", "8000", "12000").forEach { preset ->
                        FilterPill(label = "¥$preset", selected = limitStr == preset, onClick = { limitStr = preset })
                    }
                }
                if (!isOverall) {
                    Text("关联分类", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppCategories.expenseCategories.forEach { c ->
                            FilterPill(
                                label = "${c.emoji} ${c.name}",
                                selected = catId == c.id,
                                onClick = { catId = c.id },
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(onClick = { showBudgetSheet = false }, modifier = Modifier.weight(1f).height(48.dp), shape = CircleShape) {
                        Text("取消")
                    }
                    Button(
                        onClick = {
                            val lim = limitStr.toDoubleOrNull() ?: return@Button
                            onUpsertBudget(
                                (editingBudget ?: BudgetEnvelope(id = UUID.randomUUID().toString())).copy(
                                    name = name.ifBlank { if (isOverall) "月度总预算" else AppCategories.byId(catId).name },
                                    limitAmount = lim,
                                    categoryId = catId,
                                    isOverall = isOverall,
                                )
                            )
                            showBudgetSheet = false
                        },
                        enabled = (limitStr.toDoubleOrNull() ?: 0.0) > 0,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = CircleShape,
                    ) { Text("保存预算") }
                }
            }
        }
    }

    if (showGoalSheet) {
        var name by remember { mutableStateOf(editingGoal?.name.orEmpty()) }
        var targetStr by remember { mutableStateOf(editingGoal?.targetAmount?.takeIf { it > 0 }?.toString().orEmpty()) }
        var currentStr by remember { mutableStateOf((editingGoal?.currentAmount ?: 0.0).toString()) }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = { showGoalSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SheetTitleHeader(
                    icon = Icons.Default.Flag,
                    title = if (editingGoal == null) "新建储蓄目标" else "编辑储蓄目标",
                    subtitle = "拆解大额心愿或备用金进度",
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("应急备用金", "旅行基金", "换新手机", "学习课程").forEach { tag ->
                        FilterPill(label = tag, selected = name == tag, onClick = { name = tag })
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("目标名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = targetStr,
                    onValueChange = { targetStr = it },
                    label = { Text("目标金额 (CNY)") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = currentStr,
                    onValueChange = { currentStr = it },
                    label = { Text("已存金额 (CNY)") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(onClick = { showGoalSheet = false }, modifier = Modifier.weight(1f).height(48.dp), shape = CircleShape) { Text("取消") }
                    Button(
                        onClick = {
                            val target = targetStr.toDoubleOrNull() ?: return@Button
                            val cur = currentStr.toDoubleOrNull() ?: 0.0
                            onUpsertGoal(
                                (editingGoal ?: SavingsGoal(id = UUID.randomUUID().toString())).copy(
                                    name = name.ifBlank { "储蓄目标" },
                                    targetAmount = target,
                                    currentAmount = cur,
                                )
                            )
                            showGoalSheet = false
                        },
                        enabled = (targetStr.toDoubleOrNull() ?: 0.0) > 0,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = CircleShape,
                    ) { Text("保存目标") }
                }
            }
        }
    }

    depositGoal?.let { g ->
        var deltaStr by remember { mutableStateOf("") }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { depositGoal = null },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SheetTitleHeader(
                    icon = Icons.Default.Savings,
                    title = "存入「${g.name}」",
                    subtitle = "快速记录一笔目标攒钱进度",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("100", "200", "500", "1000").forEach { amt ->
                        FilterPill(label = "+¥$amt", selected = deltaStr == amt, onClick = { deltaStr = amt })
                    }
                }
                OutlinedTextField(
                    value = deltaStr,
                    onValueChange = { deltaStr = it },
                    label = { Text("存入金额") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(onClick = { depositGoal = null }, modifier = Modifier.weight(1f).height(48.dp), shape = CircleShape) { Text("取消") }
                    Button(
                        onClick = {
                            val d = deltaStr.toDoubleOrNull() ?: return@Button
                            onAddToGoal(g.id, d)
                            depositGoal = null
                        },
                        enabled = (deltaStr.toDoubleOrNull() ?: 0.0) > 0,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = CircleShape,
                    ) { Text("确认存入") }
                }
            }
        }
    }

    if (showSubSheet) {
        var name by remember { mutableStateOf(editingSub?.name.orEmpty()) }
        var amtStr by remember { mutableStateOf(editingSub?.amount?.takeIf { it > 0 }?.toString().orEmpty()) }
        var dayStr by remember { mutableStateOf((editingSub?.billingDay ?: 1).toString()) }
        var cycleStr by remember { mutableStateOf((editingSub?.cycleMonths ?: 1).toString()) }
        var catId by remember { mutableStateOf(editingSub?.categoryId ?: "digital") }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = { showSubSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SheetTitleHeader(
                    icon = Icons.Default.Autorenew,
                    title = if (editingSub == null) "新增周期订阅" else "编辑周期订阅",
                    subtitle = "到点前在首页订阅雷达提前预警扣费",
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("iCloud+", "微信音乐/会员", "ChatGPT/Claude", "话费宽带", "房租").forEach { tag ->
                        FilterPill(label = tag, selected = name == tag, onClick = { name = tag })
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("订阅名称") }, singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = amtStr, onValueChange = { amtStr = it }, label = { Text("每期金额") }, singleLine = true, shape = RoundedCornerShape(16.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = dayStr, onValueChange = { dayStr = it }, label = { Text("每月扣款日(1-31)") }, singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(value = cycleStr, onValueChange = { cycleStr = it }, label = { Text("周期(月)") }, singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.weight(1f), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppCategories.expenseCategories.take(8).forEach { c ->
                        FilterPill(label = "${c.emoji} ${c.name}", selected = catId == c.id, onClick = { catId = c.id })
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(onClick = { showSubSheet = false }, modifier = Modifier.weight(1f).height(48.dp), shape = CircleShape) { Text("取消") }
                    Button(
                        onClick = {
                            val amt = amtStr.toDoubleOrNull() ?: return@Button
                            val day = (dayStr.toIntOrNull() ?: 1).coerceIn(1, 31)
                            val cyc = (cycleStr.toIntOrNull() ?: 1).coerceAtLeast(1)
                            onUpsertSubscription(
                                (editingSub ?: RecurringPlan(id = UUID.randomUUID().toString())).copy(
                                    name = name.ifBlank { "周期计划" },
                                    amount = amt,
                                    billingDay = day,
                                    cycleMonths = cyc,
                                    categoryId = catId,
                                )
                            )
                            showSubSheet = false
                        },
                        enabled = (amtStr.toDoubleOrNull() ?: 0.0) > 0,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = CircleShape,
                    ) { Text("保存订阅") }
                }
            }
        }
    }

    // Create / Edit Named Period Collection Sheet (彻底告别简陋弹框与手输日期！)
    if (showPeriodSheet) {
        var name by remember { mutableStateOf(editingPeriod?.name.orEmpty()) }
        var startDate by remember {
            mutableStateOf(editingPeriod?.let { parseIsoLocal(it.startAt).toLocalDate() } ?: LocalDate.now())
        }
        var endDate by remember {
            mutableStateOf(editingPeriod?.let { parseIsoLocal(it.endAt).toLocalDate() } ?: LocalDate.now().plusDays(6))
        }
        var activePreset by remember { mutableStateOf("7天") }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = { showPeriodSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                SheetTitleHeader(
                    icon = Icons.Default.CalendarMonth,
                    title = if (editingPeriod == null) "创建账期集合" else "编辑账期集合",
                    subtitle = "用时间区间聚合一趟旅行、出差或活动专账",
                )

                Text("常用场景名（点选填入）", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    listOf("✈️ 旅行专账", "🏠 装修预算", "💼 出差报销", "🧧 假期聚会", "📚 备考进修").forEach { preset ->
                        val pure = preset.substringAfter(" ")
                        FilterPill(label = preset, selected = name == pure, onClick = { name = pure })
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("集合 / 账期名称") },
                    placeholder = { Text("例如：云南5日游 / 春节开销") },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                Text("一键选择跨度", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val today = LocalDate.now()
                    val presets = listOf(
                        "本周" to (today.minusDays((today.dayOfWeek.value - 1).toLong()) to today.plusDays((7 - today.dayOfWeek.value).toLong())),
                        "7天" to (today to today.plusDays(6)),
                        "14天" to (today to today.plusDays(13)),
                        "本月" to (YearMonth.from(today).atDay(1) to YearMonth.from(today).atEndOfMonth()),
                        "30天" to (today to today.plusDays(29)),
                    )
                    presets.forEach { (label, range) ->
                        FilterPill(
                            label = label,
                            selected = activePreset == label,
                            onClick = {
                                activePreset = label
                                startDate = range.first
                                endDate = range.second
                            },
                        )
                    }
                }

                // Clean Stepper Date Adjuster Cards (No ugly manual YYYY-MM-DD typing required!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    DateStepperCard(
                        title = "开始日期",
                        date = startDate,
                        onMinus = { activePreset = ""; startDate = startDate.minusDays(1); if (endDate.isBefore(startDate)) endDate = startDate },
                        onPlus = { activePreset = ""; startDate = startDate.plusDays(1); if (endDate.isBefore(startDate)) endDate = startDate },
                        modifier = Modifier.weight(1f),
                    )
                    DateStepperCard(
                        title = "结束日期",
                        date = endDate,
                        onMinus = { activePreset = ""; val next = endDate.minusDays(1); if (!next.isBefore(startDate)) endDate = next },
                        onPlus = { activePreset = ""; endDate = endDate.plusDays(1) },
                        modifier = Modifier.weight(1f),
                    )
                }

                val spanDays = (endDate.toEpochDay() - startDate.toEpochDay() + 1).coerceAtLeast(1)
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "当前集合跨度：$startDate 至 $endDate（共 $spanDays 天，不与其他账期重叠即可保存）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(onClick = { showPeriodSheet = false }, modifier = Modifier.weight(1f).height(48.dp), shape = CircleShape) {
                        Text("取消")
                    }
                    Button(
                        onClick = {
                            val ok = onUpsertPeriod(
                                (editingPeriod ?: LedgerPeriod(id = UUID.randomUUID().toString())).copy(
                                    name = name.ifBlank { "自定义集合" },
                                    startAt = startDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toString(),
                                    endAt = endDate.atTime(23, 59, 59).atZone(ZoneId.systemDefault()).toInstant().toString(),
                                )
                            )
                            if (ok) showPeriodSheet = false
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = CircleShape,
                    ) {
                        Text("创建集合")
                    }
                }
            }
        }
    }

    if (showAccountSheet) {
        var name by remember { mutableStateOf(editingAccount?.name.orEmpty()) }
        var balStr by remember { mutableStateOf((editingAccount?.initialBalance ?: 0.0).toString()) }
        var channel by remember { mutableStateOf(editingAccount?.channel ?: PaymentChannel.bankCard) }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

        ModalBottomSheet(
            onDismissRequest = { showAccountSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SheetTitleHeader(
                    icon = Icons.Default.AccountBalanceWallet,
                    title = if (editingAccount == null) "新增资产账户" else "编辑资产账户",
                    subtitle = "绑定微信/支付宝/银行卡自动跟踪实时余额",
                )
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("账户名称") }, placeholder = { Text("例如：招行工资卡 / 微信零钱") }, singleLine = true, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = balStr, onValueChange = { balStr = it }, label = { Text("初始余额 (CNY)") }, singleLine = true, shape = RoundedCornerShape(16.dp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
                Text("绑定支付渠道", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaymentChannel.entries.forEach { ch ->
                        FilterPill(label = ch.label, selected = channel == ch, onClick = { channel = ch })
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(onClick = { showAccountSheet = false }, modifier = Modifier.weight(1f).height(48.dp), shape = CircleShape) { Text("取消") }
                    Button(
                        onClick = {
                            val bal = balStr.toDoubleOrNull() ?: 0.0
                            onUpsertAccount(
                                (editingAccount ?: AssetAccount(id = UUID.randomUUID().toString())).copy(
                                    name = name.ifBlank { channel.label },
                                    initialBalance = bal,
                                    channel = channel,
                                )
                            )
                            showAccountSheet = false
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = CircleShape,
                    ) { Text("保存账户") }
                }
            }
        }
    }
}

@Composable
private fun SheetTitleHeader(
    icon: ImageVector,
    title: String,
    subtitle: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun DateStepperCard(
    title: String,
    date: LocalDate,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(title, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(date.toString(), style = MaterialTheme.typography.titleSmall.tabular(), fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.weight(1f).clip(CircleShape).clickable(onClick = onMinus),
                ) {
                    Box(Modifier.padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Text("-1天", style = MaterialTheme.typography.labelSmall)
                    }
                }
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.weight(1f).clip(CircleShape).clickable(onClick = onPlus),
                ) {
                    Box(Modifier.padding(vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Text("+1天", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyPlanCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    ctaLabel: String,
    onCta: () -> Unit,
) {
    ChaoxiCard(shape = RoundedCornerShape(24.dp), contentPadding = 26.dp) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(28.dp))
            }
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))
            Button(onClick = onCta, shape = CircleShape) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text(ctaLabel)
            }
        }
    }
}
