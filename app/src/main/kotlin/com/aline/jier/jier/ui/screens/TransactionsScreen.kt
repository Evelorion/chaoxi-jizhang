package com.aline.jier.jier.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import kotlinx.coroutines.delay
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

private enum class PrimaryTxFilter {
    ALL,
    EXPENSE,
    INCOME,
    REVIEW,
}

private enum class SourceTxFilter {
    ALL,
    TRANSFER,
    AUTO,
    WECHAT,
    ALIPAY,
    TAOBAO,
    JD,
    PDD,
    XIANYU,
    LOCATION,
}

@Composable
private fun PrimaryTxFilter.localizedLabel(reviewCount: Int): String = when (this) {
    PrimaryTxFilter.ALL -> tr("全部", "All", "すべて")
    PrimaryTxFilter.EXPENSE -> tr("支出", "Expense", "支出")
    PrimaryTxFilter.INCOME -> tr("收入", "Income", "収入")
    PrimaryTxFilter.REVIEW -> if (reviewCount > 0) {
        tr("待审 $reviewCount", "Review $reviewCount", "確認 $reviewCount")
    } else {
        tr("待确认", "Review", "確認")
    }
}

@Composable
private fun SourceTxFilter.localizedLabel(): String = when (this) {
    SourceTxFilter.ALL -> tr("全部来源", "All Sources", "すべて")
    SourceTxFilter.TRANSFER -> tr("转账", "Transfer", "振替")
    SourceTxFilter.AUTO -> tr("自动导入", "Auto", "自動")
    SourceTxFilter.WECHAT -> tr("微信", "WeChat", "WeChat")
    SourceTxFilter.ALIPAY -> tr("支付宝", "Alipay", "Alipay")
    SourceTxFilter.TAOBAO -> tr("淘宝", "Taobao", "Taobao")
    SourceTxFilter.JD -> tr("京东", "JD", "JD")
    SourceTxFilter.PDD -> tr("拼多多", "PDD", "PDD")
    SourceTxFilter.XIANYU -> tr("闲鱼", "Xianyu", "Xianyu")
    SourceTxFilter.LOCATION -> tr("含位置", "Location", "場所あり")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(
    book: LedgerBook,
    highlightedEntryIds: Set<String>,
    onClearHighlight: () -> Unit,
    onEditEntry: (LedgerEntry) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onApproveEntry: (LedgerEntry) -> Unit = {},
    onRestoreEntry: (LedgerEntry) -> Unit = {},
) {
    val masked = LocalMaskAmounts.current
    val isDark = isAppInDarkTheme()
    var search by rememberSaveable { mutableStateOf("") }
    var primaryFilter by rememberSaveable { mutableStateOf(PrimaryTxFilter.ALL) }
    var sourceFilter by rememberSaveable { mutableStateOf(SourceTxFilter.ALL) }
    var selectedPeriodId by rememberSaveable { mutableStateOf<String?>(null) }
    var showSourceMenu by remember { mutableStateOf(false) }
    var detailEntry by remember { mutableStateOf<LedgerEntry?>(null) }
    var lastDeletedEntry by remember { mutableStateOf<LedgerEntry?>(null) }
    var quickApproveMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(lastDeletedEntry?.id) {
        if (lastDeletedEntry != null) {
            delay(4500)
            lastDeletedEntry = null
        }
    }
    LaunchedEffect(quickApproveMsg) {
        if (quickApproveMsg != null) {
            delay(2200)
            quickApproveMsg = null
        }
    }

    val reviewTotal = remember(book.entries) { book.entries.count { it.needsReview } }

    val filtered = remember(book.entries, book.periods, search, primaryFilter, sourceFilter, selectedPeriodId, highlightedEntryIds) {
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
            val passPrimary = when (primaryFilter) {
                PrimaryTxFilter.ALL -> true
                PrimaryTxFilter.EXPENSE -> entry.type == EntryType.expense
                PrimaryTxFilter.INCOME -> entry.type == EntryType.income
                PrimaryTxFilter.REVIEW -> entry.needsReview
            }
            if (!passPrimary) return@filter false

            when (sourceFilter) {
                SourceTxFilter.ALL -> true
                SourceTxFilter.TRANSFER -> entry.type == EntryType.transfer
                SourceTxFilter.AUTO -> entry.autoCaptured
                SourceTxFilter.WECHAT -> entry.sourceLabel.contains("微信") || entry.channel.name == "wechatPay"
                SourceTxFilter.ALIPAY -> entry.sourceLabel.contains("支付宝") || entry.channel.name == "alipay"
                SourceTxFilter.TAOBAO -> entry.sourceLabel.contains("淘宝") || entry.tags.any { it.contains("淘宝") }
                SourceTxFilter.JD -> entry.sourceLabel.contains("京东") || entry.tags.any { it.contains("京东") }
                SourceTxFilter.PDD -> entry.sourceLabel.contains("拼多多") || entry.tags.any { it.contains("拼多多") }
                SourceTxFilter.XIANYU -> entry.sourceLabel.contains("闲鱼") || entry.tags.any { it.contains("闲鱼") }
                SourceTxFilter.LOCATION -> entry.locationInfo.isNotBlank() || entry.latitude != null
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

    Box(modifier = Modifier.fillMaxSize()) {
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

                // Clean 2-level Filter Bar: Primary Segmented Pills + Source/Period Dropdown
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        PrimaryTxFilter.entries.forEach { f ->
                            ChaoxiFilterPill(
                                label = f.localizedLabel(reviewTotal),
                                selected = primaryFilter == f,
                                onClick = { primaryFilter = f },
                            )
                        }
                    }
                    Box {
                        val activePeriod = selectedPeriodId?.let { id -> book.periods.firstOrNull { it.id == id } }
                        val hasSubFilter = sourceFilter != SourceTxFilter.ALL || activePeriod != null
                        Surface(
                            onClick = { showSourceMenu = true },
                            shape = CircleShape,
                            color = if (hasSubFilter) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(
                                0.7.dp,
                                if (hasSubFilter) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.24f else 0.45f),
                            ),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    Icons.Default.FilterList,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = if (hasSubFilter) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = when {
                                        activePeriod != null -> activePeriod.name
                                        sourceFilter != SourceTxFilter.ALL -> sourceFilter.localizedLabel()
                                        else -> tr("来源", "Source", "経路")
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (hasSubFilter) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = showSourceMenu,
                            onDismissRequest = { showSourceMenu = false },
                        ) {
                            SourceTxFilter.entries.forEach { src ->
                                DropdownMenuItem(
                                    text = { Text(src.localizedLabel()) },
                                    trailingIcon = if (sourceFilter == src && selectedPeriodId == null) {
                                        { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                    } else null,
                                    onClick = {
                                        sourceFilter = src
                                        selectedPeriodId = null
                                        showSourceMenu = false
                                    },
                                )
                            }
                            if (book.periods.isNotEmpty()) {
                                HorizontalDivider()
                                book.periods.forEach { period ->
                                    val pActive = selectedPeriodId == period.id
                                    DropdownMenuItem(
                                        text = { Text("${tr("账期", "Period", "期間")} · ${period.name}") },
                                        trailingIcon = if (pActive) {
                                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                        } else null,
                                        onClick = {
                                            selectedPeriodId = if (pActive) null else period.id
                                            showSourceMenu = false
                                        },
                                    )
                                }
                            }
                        }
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

                            // Inner Entries separated by sleek inset dividers + Swipe Left Delete / Swipe Right Confirm-Edit
                            dayEntries.forEachIndexed { idx, entry ->
                                if (idx > 0) {
                                    HorizontalDivider(
                                        thickness = 0.6.dp,
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.35f),
                                        modifier = Modifier.padding(start = 70.dp, end = 16.dp),
                                    )
                                }
                                key(entry.id) {
                                    val dismissState = rememberSwipeToDismissBoxState(
                                        confirmValueChange = { target ->
                                            when (target) {
                                                SwipeToDismissBoxValue.EndToStart -> {
                                                    lastDeletedEntry = entry
                                                    onDeleteEntry(entry.id)
                                                    true
                                                }
                                                SwipeToDismissBoxValue.StartToEnd -> {
                                                    if (entry.needsReview) {
                                                        onApproveEntry(entry)
                                                        quickApproveMsg = "已确认「${entry.title.ifBlank { entry.merchant.ifBlank { "账单" } }}」"
                                                    } else {
                                                        onEditEntry(entry)
                                                    }
                                                    false
                                                }
                                                SwipeToDismissBoxValue.Settled -> false
                                            }
                                        },
                                    )
                                    SwipeToDismissBox(
                                        state = dismissState,
                                        backgroundContent = {
                                            val dir = dismissState.dismissDirection
                                            val isDelete = dir == SwipeToDismissBoxValue.EndToStart
                                            val isStart = dir == SwipeToDismissBoxValue.StartToEnd
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .background(
                                                        when {
                                                            isDelete -> MaterialTheme.colorScheme.errorContainer
                                                            isStart -> MaterialTheme.colorScheme.primaryContainer
                                                            else -> Color.Transparent
                                                        }
                                                    )
                                                    .padding(horizontal = 20.dp),
                                                contentAlignment = if (isDelete) Alignment.CenterEnd else Alignment.CenterStart,
                                            ) {
                                                if (isDelete) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    ) {
                                                        Text(
                                                            tr("删除", "Delete", "削除"),
                                                            style = MaterialTheme.typography.labelLarge,
                                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                                        )
                                                        Icon(
                                                            Icons.Default.Delete,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.onErrorContainer,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                    }
                                                } else if (isStart) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    ) {
                                                        Icon(
                                                            if (entry.needsReview) Icons.Default.Check else Icons.Default.Edit,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                                            modifier = Modifier.size(18.dp),
                                                        )
                                                        Text(
                                                            if (entry.needsReview) tr("确认无误", "Approve", "確認") else tr("编辑", "Edit", "編集"),
                                                            style = MaterialTheme.typography.labelLarge,
                                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        )
                                                    }
                                                }
                                            }
                                        },
                                    ) {
                                        Box(modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow)) {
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
            }
        }
    }

    // Floating Undo Delete / Quick Confirm Pill
    AnimatedVisibility(
        visible = lastDeletedEntry != null || quickApproveMsg != null,
        enter = slideInVertically { it } + fadeIn(),
        exit = slideOutVertically { it } + fadeOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(horizontal = 20.dp, vertical = 96.dp),
    ) {
        val deleted = lastDeletedEntry
        if (deleted != null) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = tr(
                            "已删除「${deleted.title.ifBlank { deleted.merchant.ifBlank { "记录" } }}」",
                            "Deleted entry",
                            "削除しました",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    TextButton(
                        onClick = {
                            onRestoreEntry(deleted)
                            lastDeletedEntry = null
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                    ) {
                        Text(
                            tr("撤销", "Undo", "元に戻す"),
                            color = MaterialTheme.colorScheme.inversePrimary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        } else if (quickApproveMsg != null) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shadowElevation = 4.dp,
            ) {
                Text(
                    text = quickApproveMsg.orEmpty(),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                )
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
                        if (entry.type == EntryType.expense && entry.refundedAmount > 0.0) {
                            add(
                                "退款净额核算" to "原实付 ${currency.format(entry.amount, masked = masked)} · 已退 ${currency.format(entry.refundedAmount, masked = masked)} · 净支出 ${currency.format(entry.netAmount, masked = masked)}（共 ${entry.linkedRefundEntryIds.size} 笔退款）"
                            )
                        } else if (entry.isLinkedRefund) {
                            add("关联原单" to "已自动冲抵原支出流水（不重复计入月度总收入）")
                        } else if (entry.linkedRefundEntryIds.isNotEmpty()) {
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
