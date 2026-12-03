package com.aline.jier.jier.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.ui.components.ChaoxiCard
import com.aline.jier.jier.ui.components.GroupedList
import com.aline.jier.jier.ui.components.GroupedRow
import com.aline.jier.jier.ui.components.ListItemPosition
import com.aline.jier.jier.ui.components.SectionHeader
import com.aline.jier.jier.ui.components.WavyMeter
import com.aline.jier.jier.ui.theme.LocalMaskAmounts
import com.aline.jier.jier.ui.theme.tabular
import com.aline.jier.jier.model.localizedName
import com.aline.jier.jier.model.tr
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

private enum class InsightsPeriod(val label: String) {
    THIS_MONTH("本月"),
    LAST_MONTH("上月"),
    LAST_3_MONTHS("近3月"),
    THIS_YEAR("今年"),
}

@Composable
private fun InsightsPeriod.localizedLabel(): String = when (this) {
    InsightsPeriod.THIS_MONTH -> tr("本月", "This Month", "今月")
    InsightsPeriod.LAST_MONTH -> tr("上月", "Last Month", "先月")
    InsightsPeriod.LAST_3_MONTHS -> tr("近3月", "3 Months", "過去3ヶ月")
    InsightsPeriod.THIS_YEAR -> tr("今年", "This Year", "今年")
}

@Composable
fun InsightsScreen(
    book: LedgerBook,
    onOpenSpendMap: () -> Unit,
    onOpenAskAi: () -> Unit,
    onDrillDownEntries: (List<String>) -> Unit,
) {
    val masked = LocalMaskAmounts.current
    var period by rememberSaveable { mutableStateOf(InsightsPeriod.THIS_MONTH) }
    var typeFilter by rememberSaveable { mutableStateOf(EntryType.expense) }
    var showDonutChart by rememberSaveable { mutableStateOf(true) }
    var selectedSliceIdx by rememberSaveable { mutableStateOf<Int?>(null) }

    val today = remember { LocalDate.now() }
    val ym = remember { YearMonth.from(today) }

    val range = remember(period, today) {
        when (period) {
            InsightsPeriod.THIS_MONTH -> ym.atDay(1) to today
            InsightsPeriod.LAST_MONTH -> ym.minusMonths(1).atDay(1) to ym.minusMonths(1).atEndOfMonth()
            InsightsPeriod.LAST_3_MONTHS -> ym.minusMonths(2).atDay(1) to today
            InsightsPeriod.THIS_YEAR -> LocalDate.of(today.year, 1, 1) to today
        }
    }

    val filtered = remember(book.entries, range, typeFilter) {
        book.entries.filter { e ->
            if (e.type != typeFilter) return@filter false
            val d = e.occurredLocalDateTime().toLocalDate()
            !d.isBefore(range.first) && !d.isAfter(range.second)
        }
    }

    val totalCny = remember(filtered, book.settings) {
        filtered.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
    }

    // Previous equal period comparison
    val prevTotalCny = remember(book.entries, range, typeFilter, book.settings) {
        val prevYm = ym.minusMonths(1)
        val prevStart = prevYm.atDay(1)
        val prevEnd = prevYm.atDay(minOf(today.dayOfMonth, prevYm.lengthOfMonth()))
        book.entries.filter { e ->
            e.type == typeFilter &&
                !e.occurredLocalDateTime().toLocalDate().isBefore(prevStart) &&
                !e.occurredLocalDateTime().toLocalDate().isAfter(prevEnd)
        }.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
    }

    val momPct = remember(totalCny, prevTotalCny, period) {
        if (period != InsightsPeriod.THIS_MONTH || prevTotalCny <= 0.0) null
        else (((totalCny - prevTotalCny) / prevTotalCny) * 100).toInt()
    }

    // 6-month trend bars
    val sixMonthBars = remember(book.entries, typeFilter, book.settings, ym) {
        (5 downTo 0).map { back ->
            val m = ym.minusMonths(back.toLong())
            val sum = book.entries.filter {
                it.type == typeFilter && YearMonth.from(it.occurredLocalDateTime().toLocalDate()) == m
            }.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
            "${m.monthValue}月" to sum
        }
    }

    val catBreakdown = remember(filtered, book.settings) {
        filtered.groupBy { it.categoryId }
            .map { (catId, list) ->
                val sum = list.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                Triple(AppCategories.byId(catId), sum, list.map { it.id })
            }
            .sortedByDescending { it.second }
    }

    val moodList = remember(filtered, book.settings) {
        LedgerStatsEngine.moodBreakdown(filtered, book.settings)
    }

    val sankeyFlows = remember(filtered, book.settings) {
        LedgerStatsEngine.sankeyFlows(filtered, book.settings)
    }

    val pillarTotals = remember(filtered, book.settings) {
        LedgerStatsEngine.lifePillarTotals(filtered, book.settings)
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 110.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("洞察分析", "Insights", "分析レポート"), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                FilledTonalButton(onClick = onOpenSpendMap, shape = CircleShape) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(tr("消费地图", "Spend Map", "支出マップ"))
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    InsightsPeriod.entries.forEach { p ->
                        FilterChip(
                            selected = period == p,
                            onClick = { period = p },
                            label = { Text(p.localizedLabel()) },
                            shape = CircleShape,
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        EntryType.expense to tr("筛选 · 支出", "Filter · Expense", "表示 · 支出"),
                        EntryType.income to tr("筛选 · 收入", "Filter · Income", "表示 · 収入"),
                    ).forEach { (t, lbl) ->
                        FilterChip(
                            selected = typeFilter == t,
                            onClick = { typeFilter = t },
                            label = { Text(lbl) },
                            shape = CircleShape,
                        )
                    }
                }
            }
        }

        // PennyWise Hero Trend Bar Card (Screenshot 4!)
        item {
            ChaoxiCard(shape = MaterialTheme.shapes.extraLarge, contentPadding = 20.dp) {
                Text(
                    text = "${if (typeFilter == EntryType.expense) tr("支出", "Expense", "支出") else tr("收入", "Income", "収入")} · ${period.localizedLabel()}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = Currencies.cny.format(totalCny, masked = masked),
                    style = MaterialTheme.typography.displaySmall.tabular(),
                    fontWeight = FontWeight.Bold,
                )
                if (momPct != null) {
                    Spacer(Modifier.height(6.dp))
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = if (momPct <= 0) "↘ 较上月同期少 ${abs(momPct)}%" else "↗ 较上月同期多 $momPct%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                MonthlyPillBarChart(bars = sixMonthBars, masked = masked)
            }
        }

        // Category Breakdown with WavyMeters & List/Ring toggle
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SectionHeader(title = "分类结构", modifier = Modifier.weight(1f))
                IconButton(onClick = { showDonutChart = !showDonutChart }) {
                    Icon(
                        imageVector = if (showDonutChart) Icons.AutoMirrored.Filled.ViewList else Icons.Default.PieChart,
                        contentDescription = "切换饼图或条形列表",
                    )
                }
            }
            if (catBreakdown.isEmpty()) {
                ChaoxiCard {
                    Text("所选周期暂无${typeFilter.label}数据", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (showDonutChart) {
                val topFive = catBreakdown.take(5)
                val othersAmt = catBreakdown.drop(5).sumOf { it.second }
                val othersIds = catBreakdown.drop(5).flatMap { it.third }
                val chartSlices = buildList {
                    topFive.forEach { add(Color(it.first.colorHex) to it.second.toFloat()) }
                    if (othersAmt > 0.01) {
                        add(MaterialTheme.colorScheme.outlineVariant to othersAmt.toFloat())
                    }
                }
                val activeSlice = selectedSliceIdx?.takeIf { it in chartSlices.indices }
                val activeCategoryInfo = activeSlice?.let { idx ->
                    if (idx < topFive.size) {
                        val (cat, amt, ids) = topFive[idx]
                        Triple(cat.name, amt, ids)
                    } else {
                        Triple("其他分类", othersAmt, othersIds)
                    }
                }
                ChaoxiCard(shape = MaterialTheme.shapes.extraLarge, contentPadding = 18.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        Box(
                            modifier = Modifier.size(144.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CategoryDonutChart(
                                slices = chartSlices,
                                selectedIdx = activeSlice,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                val centerLabel = activeCategoryInfo?.first ?: typeFilter.label
                                val centerAmt = activeCategoryInfo?.second ?: totalCny
                                Text(
                                    text = centerLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                                Text(
                                    text = if (masked) "•••" else if (centerAmt >= 1000) "¥${"%.1f".format(centerAmt / 1000)}k" else "¥${centerAmt.toInt()}",
                                    style = MaterialTheme.typography.titleMedium.tabular(),
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            topFive.forEachIndexed { idx, (cat, amt, ids) ->
                                val pct = if (totalCny > 0) (amt / totalCny * 100).toInt() else 0
                                val isSel = activeSlice == idx
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSel) Color(cat.colorHex).copy(alpha = 0.14f) else Color.Transparent)
                                        .clickable {
                                            if (isSel && ids.isNotEmpty()) {
                                                onDrillDownEntries(ids)
                                            } else {
                                                selectedSliceIdx = if (isSel) null else idx
                                            }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(if (isSel) 10.dp else 8.dp)
                                                .clip(CircleShape)
                                                .background(Color(cat.colorHex)),
                                        )
                                        Text(
                                            "${cat.emoji} ${cat.name}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    }
                                    Text("$pct%", style = MaterialTheme.typography.bodySmall.tabular(), fontWeight = FontWeight.Bold)
                                }
                            }
                            if (othersAmt > 0.01) {
                                val otherIdx = topFive.size
                                val pct = if (totalCny > 0) (othersAmt / totalCny * 100).toInt() else 0
                                val isSel = activeSlice == otherIdx
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSel) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
                                        .clickable {
                                            if (isSel && othersIds.isNotEmpty()) {
                                                onDrillDownEntries(othersIds)
                                            } else {
                                                selectedSliceIdx = if (isSel) null else otherIdx
                                            }
                                        }
                                        .padding(horizontal = 6.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(if (isSel) 10.dp else 8.dp)
                                                .clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.outlineVariant),
                                        )
                                        Text("其他分类", style = MaterialTheme.typography.bodySmall, fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal)
                                    }
                                    Text("$pct%", style = MaterialTheme.typography.bodySmall.tabular(), fontWeight = FontWeight.Bold)
                                }
                            }
                            Text(
                                text = if (activeCategoryInfo != null) "再点一次「${activeCategoryInfo.first}」查看明细" else "点选分类高亮 · 再点下钻明细",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            } else {
                GroupedList {
                    catBreakdown.forEachIndexed { idx, (cat, sum, ids) ->
                        val frac = if (totalCny > 0) (sum / totalCny).toFloat().coerceIn(0f, 1f) else 0f
                        val pct = (frac * 100).toInt()
                        val catColor = Color(cat.colorHex)
                        GroupedRow(
                            position = ListItemPosition.from(idx, catBreakdown.size),
                            onClick = { onDrillDownEntries(ids) },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(catColor.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(cat.emoji, fontSize = 18.sp)
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(cat.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    Text(
                                        "${Currencies.cny.format(sum, masked = masked)} · $pct%",
                                        style = MaterialTheme.typography.bodyMedium.tabular(),
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                                WavyMeter(
                                    fraction = frac,
                                    color = catColor,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    dense = true,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 30-Day Spending Heatmap
        item {
            SectionHeader("近 28 天消费热力图")
            Spacer(Modifier.height(8.dp))
            ChaoxiCard(shape = MaterialTheme.shapes.extraLarge) {
                SpendingHeatmapGrid(
                    book = book,
                    typeFilter = typeFilter,
                    today = today,
                )
            }
        }

        // Life Pillars
        if (pillarTotals.isNotEmpty() && typeFilter == EntryType.expense) {
            item {
                SectionHeader("生活面向覆盖")
                Spacer(Modifier.height(8.dp))
                GroupedList {
                    val items = pillarTotals.entries.sortedByDescending { it.value }
                    items.forEachIndexed { idx, (pillar, amt) ->
                        val pct = if (totalCny > 0) (amt / totalCny * 100).toInt() else 0
                        GroupedRow(position = ListItemPosition.from(idx, items.size)) {
                            Text(pillar.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            Text(
                                "${Currencies.cny.format(amt, masked = masked)} ($pct%)",
                                style = MaterialTheme.typography.bodyMedium.tabular(),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }

        // Channel -> Category Flow (Sankey summary)
        if (sankeyFlows.isNotEmpty()) {
            item {
                SectionHeader("渠道 → 分类流向")
                Spacer(Modifier.height(8.dp))
                GroupedList {
                    sankeyFlows.forEachIndexed { idx, flow ->
                        val frac = if (totalCny > 0) (flow.totalCny / totalCny).toFloat().coerceIn(0f, 1f) else 0f
                        GroupedRow(position = ListItemPosition.from(idx, sankeyFlows.size)) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text("${flow.channel.label} → ${flow.category.emoji} ${flow.category.name}", style = MaterialTheme.typography.bodyMedium)
                                    Text(Currencies.cny.format(flow.totalCny, masked = masked), style = MaterialTheme.typography.bodyMedium.tabular(), fontWeight = FontWeight.SemiBold)
                                }
                                WavyMeter(
                                    fraction = frac,
                                    color = Color(flow.category.colorHex),
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    dense = true,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Mood Consumption Analysis
        if (moodList.isNotEmpty()) {
            item {
                SectionHeader("消费心情分析")
                Spacer(Modifier.height(8.dp))
                GroupedList {
                    moodList.forEachIndexed { idx, ms ->
                        GroupedRow(position = ListItemPosition.from(idx, moodList.size)) {
                            Text("${ms.mood.emoji} ${ms.mood.label}", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(Currencies.cny.format(ms.totalCny, masked = masked), style = MaterialTheme.typography.bodyMedium.tabular(), fontWeight = FontWeight.SemiBold)
                                Text("${ms.count} 笔 · 均 ${Currencies.cny.format(ms.averageCny, masked = masked)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        // Ask AI CTA Card
        item {
            ChaoxiCard(
                shape = MaterialTheme.shapes.extraLarge,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                onClick = onOpenAskAi,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("想深挖某类开销？", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("在「问 AI」里直接比较本月与上月，或按商户/关键词追问。", style = MaterialTheme.typography.bodySmall)
                    }
                    Icon(Icons.Default.AutoAwesome, contentDescription = null)
                }
            }
        }
    }
}

@Composable
private fun MonthlyPillBarChart(
    bars: List<Pair<String, Double>>,
    masked: Boolean,
) {
    if (bars.isEmpty()) return
    val maxVal = (bars.maxOfOrNull { it.second } ?: 1.0).coerceAtLeast(1.0)
    val barColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    val activeColor = MaterialTheme.colorScheme.primary
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    var selectedIdx by remember(bars.size) { mutableStateOf<Int?>(null) }
    val activeIndex = (selectedIdx ?: bars.lastIndex).coerceIn(0, bars.lastIndex)
    val activeBar = bars[activeIndex]

    fun pickIndexForOffset(x: Float, widthPx: Int): Int {
        if (widthPx <= 0 || bars.isEmpty()) return 0
        val step = widthPx.toFloat() / bars.size.toFloat()
        return (x / step).toInt().coerceIn(0, bars.lastIndex)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Live scrubbing inspector pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = "${activeBar.first} · ${Currencies.cny.format(activeBar.second, masked = masked)}",
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
            Text(
                text = tr("滑动或点按柱条查看", "Drag or tap bars", "タップで詳細"),
                style = MaterialTheme.typography.labelSmall,
                color = labelColor,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(126.dp)
                .pointerInput(bars.size) {
                    detectTapGestures { offset ->
                        selectedIdx = pickIndexForOffset(offset.x, size.width)
                    }
                }
                .pointerInput(bars.size) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        selectedIdx = pickIndexForOffset(change.position.x, size.width)
                    }
                },
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            bars.forEachIndexed { idx, (_, value) ->
                val targetRatio = (value / maxVal).toFloat().coerceIn(0.06f, 1f)
                val ratio by animateFloatAsState(
                    targetValue = targetRatio,
                    animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    label = "barHeight_$idx",
                )
                val isSelected = idx == activeIndex
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Text(
                        text = if (masked) "••" else if (value >= 1000) "¥${"%.1f".format(value / 1000)}k" else "¥${value.toInt()}",
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = if (isSelected) activeColor else labelColor,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(4.dp))
                    Canvas(modifier = Modifier.fillMaxWidth().height(92.dp)) {
                        val h = size.height * ratio
                        drawRoundRect(
                            color = if (isSelected) activeColor else barColor,
                            topLeft = Offset(0f, size.height - h),
                            size = Size(size.width, h),
                            cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx()),
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            bars.forEachIndexed { idx, (label, _) ->
                val isSelected = idx == activeIndex
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) activeColor else labelColor,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun CategoryDonutChart(
    slices: List<Pair<Color, Float>>,
    selectedIdx: Int? = null,
    modifier: Modifier = Modifier,
) {
    val nonZero = slices.filter { it.second > 0f }
    val total = nonZero.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1f)
    Canvas(modifier = modifier) {
        val baseStroke = 20.dp.toPx()
        val inset = baseStroke / 2f + 5.dp.toPx()
        val arcSize = Size(
            width = (size.width - inset * 2f).coerceAtLeast(1f),
            height = (size.height - inset * 2f).coerceAtLeast(1f),
        )
        val topLeft = Offset(inset, inset)
        if (nonZero.size <= 1) {
            val singleColor = nonZero.firstOrNull()?.first ?: Color.Gray
            drawArc(
                color = singleColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = baseStroke, cap = StrokeCap.Butt),
            )
            return@Canvas
        }
        var start = -90f
        val gapDeg = 2.5f
        slices.forEachIndexed { idx, (color, value) ->
            if (value <= 0f) return@forEachIndexed
            val rawSweep = (value / total) * 360f
            val sweep = (rawSweep - gapDeg).coerceAtLeast(2f)
            val isSel = selectedIdx == idx
            val dimmed = selectedIdx != null && !isSel
            drawArc(
                color = if (dimmed) color.copy(alpha = 0.28f) else color,
                startAngle = start,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = if (isSel) baseStroke * 1.24f else baseStroke, cap = StrokeCap.Butt),
            )
            start += rawSweep
        }
    }
}

@Composable
private fun SpendingHeatmapGrid(
    book: LedgerBook,
    typeFilter: EntryType,
    today: LocalDate,
) {
    val start = today.minusDays(27)
    val daily = remember(book.entries, typeFilter, book.settings, today) {
        val map = mutableMapOf<LocalDate, Double>()
        book.entries.filter { it.type == typeFilter }.forEach { e ->
            val d = e.occurredLocalDateTime().toLocalDate()
            if (!d.isBefore(start) && !d.isAfter(today)) {
                map[d] = (map[d] ?: 0.0) + (Currencies.entryAmountInCny(e, book.settings) ?: 0.0)
            }
        }
        map
    }
    val maxDay = (daily.values.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
    val base = MaterialTheme.colorScheme.primary
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        repeat(4) { week ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(7) { day ->
                    val d = start.plusDays((week * 7 + day).toLong())
                    val v = daily[d] ?: 0.0
                    val ratio = (v / maxDay).toFloat()
                    val bg = when {
                        v <= 0.0 -> empty
                        ratio < 0.25f -> base.copy(alpha = 0.25f)
                        ratio < 0.55f -> base.copy(alpha = 0.50f)
                        ratio < 0.80f -> base.copy(alpha = 0.75f)
                        else -> base
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1.2f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(bg),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = d.dayOfMonth.toString(),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ratio >= 0.8f) MaterialTheme.colorScheme.onPrimary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
