package com.aline.jier.jier.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.ExpenseMood
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.parseIsoLocal
import com.aline.jier.jier.model.tr
import com.aline.jier.jier.ui.components.ChaoxiCard
import com.aline.jier.jier.ui.components.ChaoxiFilterPill
import com.aline.jier.jier.ui.components.CleanTransactionRow
import com.aline.jier.jier.ui.theme.LocalMaskAmounts
import com.aline.jier.jier.ui.theme.expenseColor
import com.aline.jier.jier.ui.theme.incomeColor
import com.aline.jier.jier.ui.theme.isAppInDarkTheme
import com.aline.jier.jier.ui.theme.tabular
import com.aline.jier.jier.ui.theme.transferColor
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private enum class TxFilter(val label: String) {
    ALL("全部"),
    EXPENSE("支出"),
    INCOME("收入"),
    TRANSFER("转账"),
    AUTO("自动导入"),
    REVIEW("待确认"),
    WECHAT("微信"),
    ALIPAY("支付宝"),
    TAOBAO("淘宝"),
    JD("京东"),
    PDD("拼多多"),
    XIANYU("闲鱼"),
    LOCATION("含位置"),
}

@Composable
private fun TxFilter.localizedLabel(): String = when (this) {
    TxFilter.ALL -> tr("全部", "All", "すべて")
    TxFilter.EXPENSE -> tr("支出", "Expense", "支出")
    TxFilter.INCOME -> tr("收入", "Income", "収入")
    TxFilter.TRANSFER -> tr("转账", "Transfer", "振替")
    TxFilter.AUTO -> tr("自动导入", "Auto", "自動")
    TxFilter.REVIEW -> tr("待确认", "Review", "確認")
    TxFilter.WECHAT -> tr("微信", "WeChat", "WeChat")
    TxFilter.ALIPAY -> tr("支付宝", "Alipay", "Alipay")
    TxFilter.TAOBAO -> tr("淘宝", "Taobao", "Taobao")
    TxFilter.JD -> tr("京东", "JD", "JD")
    TxFilter.PDD -> tr("拼多多", "PDD", "PDD")
    TxFilter.XIANYU -> tr("闲鱼", "Xianyu", "Xianyu")
    TxFilter.LOCATION -> tr("含位置", "Location", "場所あり")
}

@Composable
fun TransactionsScreen(
    book: LedgerBook,
    highlightedEntryIds: Set<String>,
    onClearHighlight: () -> Unit,
    onEditEntry: (LedgerEntry) -> Unit,
    onDeleteEntry: (String) -> Unit,
) {
    val masked = LocalMaskAmounts.current
    val isDark = isAppInDarkTheme()
    var search by rememberSaveable { mutableStateOf("") }
    var selectedFilter by rememberSaveable { mutableStateOf(TxFilter.ALL) }
    var selectedPeriodId by rememberSaveable { mutableStateOf<String?>(null) }
    var detailEntry by remember { mutableStateOf<LedgerEntry?>(null) }

    val filtered = remember(book.entries, book.periods, search, selectedFilter, selectedPeriodId, highlightedEntryIds) {
        book.entries.filter { entry ->
            if (highlightedEntryIds.isNotEmpty() && entry.id !in highlightedEntryIds) return@filter false
            if (!LedgerStatsEngine.matchesTransactionQuery(entry, search, book.periods)) return@filter false
            if (selectedPeriodId != null) {
                val p = book.periods.firstOrNull { it.id == selectedPeriodId }
                if (p != null) {
                    val dt = entry.occurredLocalDateTime()
                    if (dt.isBefore(parseIsoLocal(p.startAt)) || dt.isAfter(parseIsoLocal(p.endAt))) return@filter false
                }
            }
            when (selectedFilter) {
                TxFilter.ALL -> true
                TxFilter.EXPENSE -> entry.type == EntryType.expense
                TxFilter.INCOME -> entry.type == EntryType.income
                TxFilter.TRANSFER -> entry.type == EntryType.transfer
                TxFilter.AUTO -> entry.autoCaptured
                TxFilter.REVIEW -> entry.needsReview
                TxFilter.WECHAT -> entry.sourceLabel.contains("微信") || entry.channel.name == "wechatPay"
                TxFilter.ALIPAY -> entry.sourceLabel.contains("支付宝") || entry.channel.name == "alipay"
                TxFilter.TAOBAO -> entry.sourceLabel.contains("淘宝") || entry.tags.any { it.contains("淘宝") }
                TxFilter.JD -> entry.sourceLabel.contains("京东") || entry.tags.any { it.contains("京东") }
                TxFilter.PDD -> entry.sourceLabel.contains("拼多多") || entry.tags.any { it.contains("拼多多") }
                TxFilter.XIANYU -> entry.sourceLabel.contains("闲鱼") || entry.tags.any { it.contains("闲鱼") }
                TxFilter.LOCATION -> entry.locationInfo.isNotBlank() || entry.latitude != null
            }
        }.sortedByDescending { it.occurredAt }
    }

    val groupedByDate = remember(filtered) {
        filtered.groupBy { it.occurredLocalDateTime().toLocalDate() }
            .entries.sortedByDescending { it.key }
    }

    val totalExpenseCny = remember(filtered, book.settings) {
        filtered.filter { it.type == EntryType.expense }
            .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
    }
    val totalIncomeCny = remember(filtered, book.settings) {
        filtered.filter { it.type == EntryType.income }
            .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = tr("流水明细", "Activity", "取引履歴"),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    ) {
                        Text(
                            text = tr("${filtered.size} 笔", "${filtered.size} items", "${filtered.size} 件"),
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }

                // Sleek Pill Search Box
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.24f else 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextField(
                        value = search,
                        onValueChange = { search = it },
                        placeholder = {
                            Text(
                                tr("搜索商户、物品、集合账期、卡尾号、金额…", "Search merchant, item, period, card, amount…", "店舗・品名・カード・金額で検索…"),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        trailingIcon = {
                            if (search.isNotEmpty()) {
                                IconButton(onClick = { search = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "清除", modifier = Modifier.size(18.dp))
                                }
                            }
                        },
                        singleLine = true,
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                if (highlightedEntryIds.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "当前仅显示 AI 关联的 ${highlightedEntryIds.size} 笔流水",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            TextButton(onClick = onClearHighlight, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                Text("显示全部")
                            }
                        }
                    }
                }

                // Polished Filter Pills Row
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TxFilter.entries.forEach { f ->
                        val active = selectedFilter == f
                        ChaoxiFilterPill(
                            label = f.localizedLabel(),
                            selected = active,
                            onClick = { selectedFilter = f },
                        )
                    }
                    book.periods.forEach { period ->
                        val active = selectedPeriodId == period.id
                        ChaoxiFilterPill(
                            label = "${tr("集合", "Group", "期間")}:${period.name}",
                            selected = active,
                            onClick = {
                                selectedPeriodId = if (active) null else period.id
                            },
                        )
                    }
                }

                // Cashflow Summary Split Card (PennyWise clean 2-pill metric card)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CashflowStatPill(
                        label = tr("筛选支出", "Expense", "支出合計"),
                        amountText = Currencies.cny.format(totalExpenseCny, masked = masked),
                        accent = MaterialTheme.colorScheme.expenseColor,
                        modifier = Modifier.weight(1f),
                    )
                    CashflowStatPill(
                        label = tr("筛选收入", "Income", "収入合計"),
                        amountText = Currencies.cny.format(totalIncomeCny, masked = masked),
                        accent = MaterialTheme.colorScheme.incomeColor,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        if (groupedByDate.isEmpty()) {
            item {
                ChaoxiCard(shape = RoundedCornerShape(24.dp), contentPadding = 28.dp) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.1f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.ReceiptLong,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                        Text("暂无匹配的流水记录", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "试试调整筛选标签、清空搜索词，或点击右下角 + 记一笔。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else {
            groupedByDate.forEach { (date, dayEntries) ->
                item(key = date.toString()) {
                    val today = LocalDate.now()
                    val dayTitle = when (date) {
                        today -> "今天"
                        today.minusDays(1) -> "昨天"
                        else -> "${date.monthValue}月${date.dayOfMonth}日 ${date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.CHINA)}"
                    }
                    val dayExp = dayEntries.filter { it.type == EntryType.expense }
                        .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                    val dayInc = dayEntries.filter { it.type == EntryType.income }
                        .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }

                    // Clean Single White/Elevated Daily Ledger Card with inner hairline dividers
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.45f)),
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Day Card Header Bar
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = if (isDark) 0.45f else 0.55f))
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = dayTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    Text(
                                        text = "${dayEntries.size} 笔",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (dayInc > 0) {
                                        Text(
                                            text = "收 ${Currencies.cny.format(dayInc, masked = masked)}",
                                            style = MaterialTheme.typography.labelMedium.tabular(),
                                            color = MaterialTheme.colorScheme.incomeColor,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    if (dayExp > 0) {
                                        Text(
                                            text = "支 ${Currencies.cny.format(dayExp, masked = masked)}",
                                            style = MaterialTheme.typography.labelMedium.tabular(),
                                            color = MaterialTheme.colorScheme.expenseColor,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }

                            // Inner Entries separated by sleek inset dividers
                            dayEntries.forEachIndexed { idx, entry ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        thickness = 0.6.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.35f),
                                        modifier = Modifier.padding(start = 70.dp, end = 16.dp),
                                    )
                                }
                                CleanTransactionRow(
                                    entry = entry,
                                    masked = masked,
                                    onClick = { detailEntry = entry },
                                    showDate = false,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    detailEntry?.let { entry ->
        TransactionDetailSheet(
            entry = entry,
            onDismiss = { detailEntry = null },
            onEdit = {
                detailEntry = null
                onEditEntry(entry)
            },
            onDelete = {
                detailEntry = null
                onDeleteEntry(entry.id)
            },
        )
    }
}

@Composable
private fun CashflowStatPill(
    label: String,
    amountText: String,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    val isDark = isAppInDarkTheme()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.45f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(28.dp)
                    .clip(CircleShape)
                    .background(accent),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = amountText,
                    style = MaterialTheme.typography.titleMedium.tabular(),
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionDetailSheet(
    entry: LedgerEntry,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val masked = LocalMaskAmounts.current
    val cat = AppCategories.byId(entry.categoryId)
    val catColor = Color(cat.colorHex)
    val currency = Currencies.of(entry.currency)
    val amountColor = when (entry.type) {
        EntryType.expense -> MaterialTheme.colorScheme.expenseColor
        EntryType.income -> MaterialTheme.colorScheme.incomeColor
        EntryType.transfer -> MaterialTheme.colorScheme.transferColor
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Receipt Hero Header
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.5f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(56.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(catColor.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(cat.emoji, fontSize = 26.sp)
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = entry.title.ifBlank { entry.merchant.ifBlank { cat.name } },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = currency.format(
                            amount = if (entry.type == EntryType.expense) -entry.amount else entry.amount,
                            signed = entry.type != EntryType.transfer,
                            masked = masked,
                        ),
                        style = MaterialTheme.typography.displaySmall.tabular(),
                        color = amountColor,
                        fontWeight = FontWeight.Bold,
                    )
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    ) {
                        Text(
                            text = "${entry.type.label} · ${cat.name} · ${entry.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // Receipt Details Table Card
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    val details = buildList {
                        add("商户 / 对方" to listOf(entry.merchant, entry.counterpartyName).filter { it.isNotBlank() }.distinct().joinToString(" / ").ifBlank { "无" })
                        add("支付渠道" to listOf(entry.channel.label, entry.sourceLabel, entry.fundingAccount).filter { it.isNotBlank() }.distinct().joinToString(" · "))
                        if (entry.mood != ExpenseMood.none) {
                            add("消费心情" to "${entry.mood.emoji} ${entry.mood.label}")
                        }
                        if (entry.locationInfo.isNotBlank()) {
                            add("消费地点" to entry.locationInfo)
                        }
                        if (entry.tags.isNotEmpty()) {
                            add("标签" to entry.tags.joinToString(" · "))
                        }
                        if (entry.linkedRefundEntryIds.isNotEmpty()) {
                            add("关联退款" to "已关联 ${entry.linkedRefundEntryIds.size} 笔退款/原单")
                        }
                        add("记录方式" to if (entry.autoCaptured) "通知自动记账（金额与时间事实锁定）" else "手动记账")
                        add("备注" to entry.note.ifBlank { "无" })
                    }
                    details.forEachIndexed { i, (label, value) ->
                        if (i > 0) {
                            HorizontalDivider(
                                thickness = 0.6.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                modifier = Modifier.padding(horizontal = 16.dp),
                            )
                        }
                        DetailRow(label, value)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onDelete,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = CircleShape,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("删除记录")
                }
                Button(
                    onClick = onEdit,
                    modifier = Modifier.weight(1f).height(48.dp),
                    shape = CircleShape,
                ) {
                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("编辑流水")
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.size(16.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
        )
    }
}
