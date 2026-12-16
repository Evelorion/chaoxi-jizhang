package com.aline.jier.jier.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aline.jier.jier.NotificationSourcePolicy
import com.aline.jier.jier.RawNotification
import com.aline.jier.jier.ai.LocalAiModel
import com.aline.jier.jier.ai.ModelDownloadStatus
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.AppI18n
import com.aline.jier.jier.model.AppLanguageOption
import com.aline.jier.jier.model.CategorizationRule
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.CustomCategory
import com.aline.jier.jier.model.DEFAULT_AI_CAPTURE_SPEC
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.ThemeModeOption
import com.aline.jier.jier.model.ThemePaletteOption
import com.aline.jier.jier.model.VaultSettings
import com.aline.jier.jier.model.localizedLabel
import com.aline.jier.jier.model.localizedName
import com.aline.jier.jier.model.tr
import com.aline.jier.jier.ui.ChaoxiUiState
import com.aline.jier.jier.ui.components.ChaoxiCard
import com.aline.jier.jier.ui.components.CustomCategoryCreatorDialog
import com.aline.jier.jier.ui.components.GroupedList
import com.aline.jier.jier.ui.components.GroupedRow
import com.aline.jier.jier.ui.components.ListItemPosition
import com.aline.jier.jier.ui.components.SectionHeader
import com.aline.jier.jier.ui.components.WavyMeter
import com.aline.jier.jier.ui.theme.tabular
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Composable
private fun SubPageHeader(title: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
        trailing?.invoke()
    }
}

@Composable
fun LocalAiSettingsPage(
    uiState: ChaoxiUiState,
    onBack: () -> Unit,
    onSelectModel: (LocalAiModel) -> Unit,
    onToggleMirror: (Boolean) -> Unit,
    onUpdateCaptureSpec: (String) -> Unit,
    onStartDownload: (LocalAiModel) -> Unit,
    onCancelDownload: (LocalAiModel) -> Unit,
    onDeleteModel: (LocalAiModel) -> Unit,
    onRunSelfCheck: () -> Unit,
) {
    val settings = uiState.book.settings
    var specText by remember(settings.aiCaptureSpec) { mutableStateOf(settings.aiCaptureSpec) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { SubPageHeader("本地Gemma AI 与自检", onBack) }

        item {
            ChaoxiCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("使用国内镜像加速下载 (ModelScope 魔搭)", style = MaterialTheme.typography.titleSmall)
                        Text("通过国内高速节点断点续传下载，异常时自动回退备用源并校验 SHA-256", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.useMirrorForModelDownload, onCheckedChange = onToggleMirror)
                }
            }
        }

        items(LocalAiModel.available) { model ->
            val status = uiState.downloadStatuses[model.id] ?: ModelDownloadStatus(model.id)
            val isSelected = LocalAiModel.byId(settings.localAiModelId).id == model.id
            ChaoxiCard(
                containerColor = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f) else null,
                onClick = { onSelectModel(model) },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        RadioButton(selected = isSelected, onClick = { onSelectModel(model) })
                        Column {
                            Text(model.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(model.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (status.verifiedInstalled) {
                        Icon(Icons.Default.CheckCircle, contentDescription = "已安装", tint = MaterialTheme.colorScheme.primary)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(status.statusSummary(), style = MaterialTheme.typography.labelMedium)
                if (status.isActive) {
                    Spacer(Modifier.height(6.dp))
                    WavyMeter(
                        fraction = status.progressFraction,
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        status.verifiedInstalled -> {
                            OutlinedButton(onClick = { onDeleteModel(model) }, shape = CircleShape) {
                                Text("删除模型文件")
                            }
                        }
                        status.isActive -> {
                            OutlinedButton(onClick = { onCancelDownload(model) }, shape = CircleShape) {
                                Text("取消下载")
                            }
                        }
                        else -> {
                            FilledTonalButton(onClick = { onStartDownload(model) }, shape = CircleShape) {
                                Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("下载并校验")
                            }
                        }
                    }
                }
            }
        }

        // Capture Prompt Spec
        item {
            ChaoxiCard {
                Text("自动记账生成风格要求", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = specText,
                    onValueChange = { specText = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        specText = DEFAULT_AI_CAPTURE_SPEC
                        onUpdateCaptureSpec(DEFAULT_AI_CAPTURE_SPEC)
                    }) { Text("恢复默认") }
                    Button(onClick = { onUpdateCaptureSpec(specText) }) { Text("保存风格") }
                }
            }
        }

        // Hardware & JNI Self-Check
        item {
            ChaoxiCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("本地 AI 硬件与推理自检", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Button(onClick = onRunSelfCheck, enabled = !uiState.isCheckingAi, shape = CircleShape) {
                        Text(if (uiState.isCheckingAi) "测试中…" else "运行自检")
                    }
                }
                uiState.selfCheckReport?.let { rep ->
                    Spacer(Modifier.height(10.dp))
                    Text("处理器：${rep.cpuLabel}", style = MaterialTheme.typography.bodySmall)
                    Text("JNI 原生库：${if (rep.nativeLibLoaded) "✅ 已加载" else "❌ 未加载"}", style = MaterialTheme.typography.bodySmall)
                    Text("模型文件 (${rep.modelName})：${if (rep.modelInstalled) "✅ 校验通过" else "⚠ 未下载"}", style = MaterialTheme.typography.bodySmall)
                    Text("实测推理：${if (rep.inferenceOk) "✅ 回复：${rep.sampleReply}" else "⚠ 未执行或不支持"}", style = MaterialTheme.typography.bodySmall)
                    if (rep.notice.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(rep.notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NeedsReviewPage(
    entries: List<LedgerEntry>,
    onBack: () -> Unit,
    onFixCategory: (LedgerEntry, String) -> Unit,
) {
    val items = remember(entries) { entries.filter { it.needsReview }.sortedByDescending { it.occurredAt } }
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SubPageHeader("待确认流水 (${items.size})", onBack) }
        if (items.isEmpty()) {
            item { ChaoxiCard { Text("当前没有需要确认的流水，棒棒的！") } }
        } else {
            items(items, key = { it.id }) { entry ->
                ChaoxiCard {
                    Text(
                        "${entry.title.ifBlank { entry.merchant }} · ${Currencies.of(entry.currency).format(entry.amount)}",
                        style = MaterialTheme.typography.titleMedium.tabular(),
                        fontWeight = FontWeight.Bold,
                    )
                    Text(entry.note.ifBlank { entry.sourceLabel }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text("点选正确分类（改一次即可让本地缓存记住该商户）：", style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppCategories.expenseCategories.forEach { cat ->
                            FilterChip(
                                selected = entry.categoryId == cat.id,
                                onClick = { onFixCategory(entry, cat.id) },
                                label = { Text("${cat.emoji} ${cat.name}") },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RawNotificationsPage(
    rawList: List<RawNotification>,
    onBack: () -> Unit,
    onClearAll: () -> Unit,
    onBackfill: (RawNotification, Double, EntryType, String) -> Unit,
    onRescueWithBrain: (RawNotification) -> Unit,
) {
    var backfillTarget by remember { mutableStateOf<RawNotification?>(null) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SubPageHeader("通知原文收件箱", onBack) {
                if (rawList.isNotEmpty()) {
                    TextButton(onClick = onClearAll) { Text("清空") }
                }
            }
        }
        if (rawList.isEmpty()) {
            item { ChaoxiCard { Text("收件箱暂无支付通知记录。") } }
        } else {
            items(rawList, key = { it.id }) { raw ->
                ChaoxiCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${raw.sourceLabel} · ${raw.title}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(raw.status, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(raw.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (raw.status == "needs_amount" || raw.status == "unparsed") {
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { backfillTarget = raw }, shape = CircleShape) {
                                Text("手动补记金额")
                            }
                            OutlinedButton(onClick = { onRescueWithBrain(raw) }, shape = CircleShape) {
                                Text("AI 大脑抢救")
                            }
                        }
                    }
                }
            }
        }
    }

    backfillTarget?.let { raw ->
        var amtStr by remember { mutableStateOf("") }
        var type by remember { mutableStateOf(EntryType.expense) }
        var catId by remember { mutableStateOf("daily") }
        AlertDialog(
            onDismissRequest = { backfillTarget = null },
            title = { Text("补记「${raw.sourceLabel}」") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(raw.body, style = MaterialTheme.typography.bodySmall, maxLines = 3)
                    OutlinedTextField(value = amtStr, onValueChange = { amtStr = it }, label = { Text("金额") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(EntryType.expense, EntryType.income).forEach { t ->
                            FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) })
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppCategories.expenseCategories.take(6).forEach { c ->
                            FilterChip(selected = catId == c.id, onClick = { catId = c.id }, label = { Text("${c.emoji}${c.name}") })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val amt = amtStr.toDoubleOrNull() ?: return@TextButton
                    onBackfill(raw, amt, type, catId)
                    backfillTarget = null
                }) { Text("保存补记") }
            },
            dismissButton = { TextButton(onClick = { backfillTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
fun NotificationSourcesPage(
    sources: List<NotificationSourcePolicy.SeenSource>,
    onBack: () -> Unit,
    onToggle: (String, Boolean) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { SubPageHeader("管理通知来源", onBack) }
        item {
            ChaoxiCard {
                Text(
                    "已原生内置中银香港 (BOCHK)、BoC Pay+、汇丰香港、PayMe、AlipayHK、八达通、微信、支付宝及各大银行，同一笔消费在银行卡与微信双推送时会自动去重合并。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (sources.isEmpty()) {
            item { ChaoxiCard { Text("暂未捕捉到第三方应用通知。开启通知监听权限后，收到的支付通知会自动出现在这里。") } }
        } else {
            item {
                GroupedList {
                    sources.forEachIndexed { idx, src ->
                        GroupedRow(position = ListItemPosition.from(idx, sources.size)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(src.label.ifBlank { src.packageName }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text(
                                    "${src.packageName} · 捕捉 ${src.count} 次 · ${if (src.known) "内置支持" else "陌生应用"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = src.accepted || src.trusted,
                                onCheckedChange = { onToggle(src.packageName, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomRulesPage(
    rules: List<CategorizationRule>,
    onBack: () -> Unit,
    onUpsertRule: (CategorizationRule) -> Unit,
    onDeleteRule: (String) -> Unit,
) {
    var showAdd by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SubPageHeader("自定义分类规则", onBack) {
                FilledTonalButton(onClick = { showAdd = true }, shape = CircleShape) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("新增规则")
                }
            }
        }
        if (rules.isEmpty()) {
            item { ChaoxiCard { Text("尚未添加自定义规则。命中的规则会先初判分类与标签，再交给Gemma终审。") } }
        } else {
            item {
                GroupedList {
                    rules.forEachIndexed { idx, rule ->
                        val cat = AppCategories.byId(rule.categoryId)
                        GroupedRow(position = ListItemPosition.from(idx, rules.size)) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("关键词：${rule.keyword}", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                Text("→ ${cat.emoji} ${cat.name} ${if (rule.tags.isNotEmpty()) "· ${rule.tags.joinToString()}" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = rule.enabled, onCheckedChange = { onUpsertRule(rule.copy(enabled = it)) })
                            IconButton(onClick = { onDeleteRule(rule.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = "删除")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        var kw by remember { mutableStateOf("") }
        var catId by remember { mutableStateOf("food") }
        var tagsStr by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("新增分类规则") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = kw, onValueChange = { kw = it }, label = { Text("匹配关键词（商户/标题/商品名）") }, singleLine = true)
                    OutlinedTextField(value = tagsStr, onValueChange = { tagsStr = it }, label = { Text("附加标签（逗号分隔，可选）") }, singleLine = true)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppCategories.expenseCategories.forEach { c ->
                            FilterChip(selected = catId == c.id, onClick = { catId = c.id }, label = { Text("${c.emoji}${c.name}") })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (kw.isBlank()) return@TextButton
                    val tags = tagsStr.split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
                    onUpsertRule(CategorizationRule(id = UUID.randomUUID().toString(), keyword = kw.trim(), categoryId = catId, tags = tags))
                    showAdd = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomCategoriesPage(
    customCategories: List<CustomCategory>,
    onBack: () -> Unit,
    onUpsertCustomCategory: (CustomCategory) -> Unit,
    onDeleteCustomCategory: (String) -> Unit,
) {
    var editingCategory by remember { mutableStateOf<CustomCategory?>(null) }
    var showCreate by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            SubPageHeader(tr("自定义收支分类", "Custom Categories", "カスタムカテゴリ"), onBack) {
                FilledTonalButton(onClick = { showCreate = true }) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(tr("新建", "New", "新規"))
                }
            }
        }
        item {
            ChaoxiCard {
                Text(
                    tr(
                        "自定义分类可在记账弹窗中直接选用，也会同步提供给本地Gemma AI 识别与对账统计。",
                        "Custom categories appear in Add Entry, analytics, and local Gemma AI classification.",
                        "カスタムカテゴリは記帳・集計・ローカルAI分類に自動反映されます。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (customCategories.isEmpty()) {
            item {
                ChaoxiCard {
                    Text(
                        tr(
                            "还没有自定义分类，点右上角「新建」或记账页的「➕ 自定义」即可添加（如：奶茶、摄影、宠物零食）。",
                            "No custom categories yet. Tap \"New\" above or \"➕ Custom\" when adding a transaction.",
                            "カスタムカテゴリがありません。右上の「新規」または記帳画面の「➕ カスタム」から追加できます。",
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            item {
                GroupedList {
                    customCategories.forEachIndexed { idx, cat ->
                        GroupedRow(
                            position = ListItemPosition.from(idx, customCategories.size),
                            onClick = { editingCategory = cat },
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Color(cat.colorHex).copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(cat.emoji, fontSize = 18.sp)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(cat.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${cat.type.localizedLabel()} · ${tr("自定义分类", "Custom", "カスタム")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { editingCategory = cat }) {
                                Icon(Icons.Default.Edit, contentDescription = tr("编辑分类", "Edit", "編集"), tint = MaterialTheme.colorScheme.primary)
                            }
                            IconButton(onClick = { onDeleteCustomCategory(cat.id) }) {
                                Icon(Icons.Default.Delete, contentDescription = tr("删除分类", "Delete", "削除"), tint = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
        item {
            SectionHeader("${tr("系统内置分类", "Built-in Categories", "標準カテゴリ")} (${AppCategories.builtin.size})")
        }
        item {
            ChaoxiCard {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AppCategories.builtin.forEach { cat ->
                        Surface(
                            shape = CircleShape,
                            color = Color(cat.colorHex).copy(alpha = 0.12f),
                        ) {
                            Text(
                                text = "${cat.emoji} ${cat.localizedName()}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreate) {
        CustomCategoryCreatorDialog(
            onDismiss = { showCreate = false },
            onSave = {
                onUpsertCustomCategory(it)
                showCreate = false
            },
        )
    }

    editingCategory?.let { target ->
        CustomCategoryCreatorDialog(
            initial = target,
            onDismiss = { editingCategory = null },
            onSave = {
                onUpsertCustomCategory(it)
                editingCategory = null
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CurrencyRatesPage(
    settings: VaultSettings,
    isRefreshingRates: Boolean = false,
    onBack: () -> Unit,
    onToggleAutoUpdate: (Boolean) -> Unit = {},
    onRefreshLiveRates: () -> Unit = {},
    onSetRate: (String, Double?) -> Unit,
) {
    var editingCode by remember { mutableStateOf<String?>(null) }
    val foreign = remember { Currencies.catalog.filterNot { it.isPrimary } }
    val timeLabel = remember(settings.autoRatesUpdatedAtMillis) {
        if (settings.autoRatesUpdatedAtMillis > 0L) {
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(settings.autoRatesUpdatedAtMillis))
        } else {
            "尚未获取"
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { SubPageHeader(tr("多币种与实时汇率", "Currencies & Live FX", "多通貨・リアルタイム為替"), onBack) }
        item {
            ChaoxiCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("自动联网实时换算", "Auto Live FX Sync", "自動オンライン為替換算"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            if (settings.autoCurrencyRates.isNotEmpty()) {
                                tr(
                                    "已获取 ${settings.autoCurrencyRates.size} 种汇率 · 更新于 $timeLabel" +
                                        (settings.autoRatesProvider.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()),
                                    "${settings.autoCurrencyRates.size} rates · Updated $timeLabel" +
                                        (settings.autoRatesProvider.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()),
                                    "${settings.autoCurrencyRates.size} 通貨取得済 · 更新 $timeLabel" +
                                        (settings.autoRatesProvider.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()),
                                )
                            } else {
                                tr(
                                    "解锁账本后自动从公共汇率节点拉取 1 外币 = ? CNY 实时汇率",
                                    "Automatically fetches live FX rates on vault unlock",
                                    "ロック解除時に最新の為替レートを自動取得します",
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.autoUpdateExchangeRates,
                        onCheckedChange = onToggleAutoUpdate,
                    )
                }
                Spacer(Modifier.height(10.dp))
                FilledTonalButton(
                    onClick = onRefreshLiveRates,
                    enabled = !isRefreshingRates,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (isRefreshingRates) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("正在联网获取最新汇率...", "Fetching live rates...", "最新レートを取得中..."))
                    } else {
                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("立即联网刷新全部汇率", "Refresh All Rates Now", "全通貨レートを今すぐ更新"))
                    }
                }
            }
        }
        item {
            ChaoxiCard {
                Text(
                    tr(
                        "外币流水会原样保留币种与原始金额，统计与预算按最新汇率自动折算为 CNY；若某币种填写了手动汇率，将优先使用你的手动设定。",
                        "Original foreign currencies are preserved per transaction. Reports convert to CNY automatically using live rates (manual overrides take precedence).",
                        "外貨明細は元の通貨・金額を保持したまま、最新レートで CNY へ自動換算されます（手動設定が優先）。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            GroupedList {
                foreign.forEachIndexed { idx, cur ->
                    val effectiveRate = Currencies.rateToCny(settings, cur.code)
                    val isManual = Currencies.isManualRate(settings, cur.code)
                    GroupedRow(
                        position = ListItemPosition.from(idx, foreign.size),
                        onClick = { editingCode = cur.code },
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${cur.code} · ${cur.label} (${cur.symbol})", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            Text(
                                when {
                                    effectiveRate != null && isManual -> "1 ${cur.code} = ¥${"%.4f".format(effectiveRate)} · ${tr("手动覆盖", "Manual", "手動設定")}"
                                    effectiveRate != null -> "1 ${cur.code} = ¥${"%.4f".format(effectiveRate)} · ${tr("在线实时", "Live", "リアルタイム")}"
                                    else -> tr("待联网同步或点击手动填写", "Tap to set or refresh online", "同期待機中・タップして手動設定")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (effectiveRate != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }

    editingCode?.let { code ->
        var rateStr by remember { mutableStateOf(settings.currencyRates[code]?.toString().orEmpty()) }
        val autoRate = settings.autoCurrencyRates[code]
        AlertDialog(
            onDismissRequest = { editingCode = null },
            title = { Text("自定义 $code 手动汇率") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (autoRate != null) {
                        Text(
                            "当前在线实时汇率：1 $code = ¥${"%.4f".format(autoRate)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    OutlinedTextField(
                        value = rateStr,
                        onValueChange = { rateStr = it },
                        label = { Text("1 $code = ? CNY（留空则恢复使用在线汇率）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onSetRate(code, rateStr.toDoubleOrNull())
                    editingCode = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingCode = null }) { Text("取消") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceSettingsPage(
    settings: VaultSettings,
    onBack: () -> Unit,
    onUpdateSettings: ((VaultSettings) -> VaultSettings) -> Unit,
) {
    var nameInput by remember(settings.userName) { mutableStateOf(settings.userName) }
    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { SubPageHeader(tr("语言、外观与个性化", "Language & Appearance", "言語と外観"), onBack) }

        item {
            ChaoxiCard {
                Text(tr("界面语言 / Language / 言語", "Language / 语言 / 言語", "言語 / Language / 语言"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppLanguageOption.entries.forEach { langOpt ->
                        FilterChip(
                            selected = settings.language == langOpt,
                            onClick = { onUpdateSettings { it.copy(language = langOpt) } },
                            label = { Text(langOpt.localizedLabel()) },
                        )
                    }
                }
            }
        }

        item {
            ChaoxiCard {
                Text(tr("首页问候名称", "Greeting Name", "ホーム表示名"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(value = nameInput, onValueChange = { nameInput = it }, singleLine = true, modifier = Modifier.weight(1f))
                    Button(onClick = { onUpdateSettings { it.copy(userName = nameInput.ifBlank { AppI18n.t("知账用户", "ZhiZhang User", "知帳ユーザー") }) } }) { Text(tr("保存", "Save", "保存")) }
                }
            }
        }

        item {
            ChaoxiCard {
                Text(tr("深浅模式", "Theme Mode", "テーマモード"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemeModeOption.entries.forEach { m ->
                        FilterChip(
                            selected = settings.themeMode == m,
                            onClick = { onUpdateSettings { it.copy(themeMode = m) } },
                            label = { Text(m.localizedLabel()) },
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("AMOLED 纯黑背景", "AMOLED Pure Black", "AMOLED ピュアブラック"), style = MaterialTheme.typography.titleSmall)
                        Text(tr("深色模式下采用纯黑底色与极细卡片描边", "Pure black background with crisp card borders in dark mode", "ダークモード時に純黒背景と細い境界線を使用"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.amoledDark, onCheckedChange = { v -> onUpdateSettings { it.copy(amoledDark = v) } })
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("系统动态取色 (Material You)", "Dynamic Color (Material You)", "ダイナミックカラー (Material You)"), style = MaterialTheme.typography.titleSmall)
                        Text(tr("自动提取系统壁纸强调色（卡片保持干净高对比）", "Match system wallpaper accent color with clean contrast", "壁紙のカラーに合わせて自動配色"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.useDynamicColor, onCheckedChange = { v -> onUpdateSettings { it.copy(useDynamicColor = v) } })
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = if (settings.useDynamicColor) tr("当前壁纸取色", "Wallpaper Palette", "現在の壁紙カラー") else tr("当前预设配色", "Selected Palette", "選択中のテーマカラー"),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    listOf(
                        MaterialTheme.colorScheme.primary,
                        MaterialTheme.colorScheme.primaryContainer,
                        MaterialTheme.colorScheme.secondaryContainer,
                        MaterialTheme.colorScheme.tertiaryContainer,
                    ).forEach { swatch ->
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .background(swatch, CircleShape),
                        )
                    }
                }
            }
        }

        item {
            ChaoxiCard {
                Text(tr("精选配色方案", "Color Palettes", "カラーパレット"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemePaletteOption.entries.forEach { p ->
                        FilterChip(
                            selected = !settings.useDynamicColor && settings.themePalette == p,
                            onClick = { onUpdateSettings { it.copy(useDynamicColor = false, themePalette = p) } },
                            label = { Text(p.localizedLabel()) },
                        )
                    }
                }
            }
        }

        item {
            ChaoxiCard {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(tr("摇一摇快速隐藏/显示金额", "Shake to Toggle Masked Amounts", "シェイクで金額表示を切替"), style = MaterialTheme.typography.titleSmall)
                        Text(tr("在公共场合轻晃手机即可一键打码所有金额", "Shake phone gently to mask sensitive amounts anytime", "軽く振るだけですべての金額を隠せます"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = settings.shakeToHideAmounts, onCheckedChange = { v -> onUpdateSettings { it.copy(shakeToHideAmounts = v) } })
                }
            }
        }
    }
}

@Composable
fun AiBrainConsolePage(
    uiState: ChaoxiUiState,
    onBack: () -> Unit,
    onDigestNow: () -> Unit,
    onOpenModelSettings: () -> Unit,
) {
    val telemetry = uiState.brainTelemetry
    val pending = uiState.captureStats["pendingCount"] ?: 0

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SubPageHeader("本地 AI 大脑工作台", onBack) {
                TextButton(onClick = onOpenModelSettings) { Text("模型配置") }
            }
        }

        item {
            ChaoxiCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)) {
                Text("当前状态：${telemetry.lastMode}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    "所有支付通知到达后都会由后台服务实时唤醒本地 AI 大脑，执行：FACT 锁定 → 商户实体归一化 → Bigram 历史纠错动态 Few-Shot 注入 → 时段语境压缩提示词 → 四道防线校验与自修。",
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("累计消化：${telemetry.totalProcessed} 笔", style = MaterialTheme.typography.labelLarge)
                    Text("Gemma深度：${telemetry.llmProcessed} 笔", style = MaterialTheme.typography.labelLarge)
                    Text("均耗时：${telemetry.avgLatencyMs}ms", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.height(4.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("商户归一：${telemetry.merchantNormalizedCount} 次", style = MaterialTheme.typography.labelMedium)
                    Text("纠错规则：${telemetry.ruleFixedCount} 次", style = MaterialTheme.typography.labelMedium)
                    Text("记忆命中：${telemetry.memoryHitCount} 次", style = MaterialTheme.typography.labelMedium)
                }
                val learnedSummary = remember(uiState.book.capturePathStats, uiState.book.captureDelayProfile, uiState.book.captureSequence) {
                    com.aline.jier.jier.engine.ClassificationEngine.formatPipelineLearningSummary(uiState.book)
                }
                if (learnedSummary.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = learnedSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(10.dp))
                Button(onClick = onDigestNow, modifier = Modifier.fillMaxWidth(), shape = CircleShape) {
                    Text("立即触发大脑消化（待处理 $pending · 暂存 ${uiState.stagedBrainCount}）")
                }
            }
        }

        item { SectionHeader("近期大脑思考轨迹 (${telemetry.recentTraces.size})") }

        if (telemetry.recentTraces.isEmpty()) {
            item {
                ChaoxiCard {
                    Text("暂无大脑思考轨迹。收到一笔支付通知或点击上方按钮触发消化后，这里会实时展示每笔通知的推理过程。", style = MaterialTheme.typography.bodySmall)
                }
            }
        } else {
            items(telemetry.recentTraces, key = { it.id }) { trace ->
                ChaoxiCard {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("${trace.title} (${trace.amountText})", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text("${trace.modeLabel} · ${trace.latencyMs}ms", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("商户：${trace.merchant} → 分类：${trace.categoryName}", style = MaterialTheme.typography.bodySmall)
                    Text("依据：${trace.reasoning}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CloudSyncSettingsPage(
    uiState: ChaoxiUiState,
    onBack: () -> Unit,
    onSaveConfig: (String, String, String, String) -> Unit,
    onTestConnection: (String) -> Unit,
    onFetchBootstrap: (String) -> Unit,
    onLoginAccount: (String, String, String) -> Unit,
    onSubmit2fa: (String, String) -> Unit,
    onRegisterAccount: (String, String, String, String, Boolean) -> Unit,
    onRecoverPassword: (String, String, String, String) -> Unit,
    onLogoutAccount: () -> Unit,
    onDismissRecoveryKey: () -> Unit,
    onNotify: (String) -> Unit,
    onPushSync: (String, String, String, String) -> Unit,
    onPullSync: (String, String, String, String) -> Unit,
) {
    val settings = uiState.book.settings
    val clipboard = LocalClipboardManager.current
    var syncMode by remember(uiState.cloudSessionToken) {
        mutableStateOf(if (uiState.cloudSessionToken.isNotBlank() || uiState.cloudSyncToken.isBlank()) "account" else "token")
    }
    var accountAction by remember { mutableStateOf("login") }
    var serverUrl by remember(settings.cloudServerUrl) { mutableStateOf(settings.cloudServerUrl) }
    var vaultId by remember(settings.cloudVaultId) { mutableStateOf(settings.cloudVaultId.ifBlank { "my-ledger" }) }
    var syncToken by remember(uiState.cloudSyncToken) { mutableStateOf(uiState.cloudSyncToken) }
    var e2eePass by remember(uiState.cloudPassphrase) { mutableStateOf(uiState.cloudPassphrase) }
    var useCustomOverridePass by remember { mutableStateOf(false) }

    // Account login/register/recover inputs
    var username by remember(uiState.cloudUsername) { mutableStateOf(uiState.cloudUsername) }
    var displayName by remember { mutableStateOf("") }
    var loginPassword by remember { mutableStateOf("") }
    var twoFactorCode by remember { mutableStateOf("") }
    var recoveryKeyInput by remember { mutableStateOf("") }
    var recoveryNewPassword by remember { mutableStateOf("") }

    LaunchedEffect(serverUrl) {
        val trimmed = serverUrl.trim()
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            onFetchBootstrap(trimmed)
        }
    }

    LaunchedEffect(uiState.cloudInitialized) {
        if (uiState.cloudInitialized == false) {
            accountAction = "setup-admin"
        } else if (uiState.cloudInitialized == true && accountAction == "setup-admin") {
            accountAction = "login"
        }
    }

    val timeLabel = remember(settings.cloudLastSyncedAtMillis) {
        if (settings.cloudLastSyncedAtMillis <= 0L) "" else {
            SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                .format(Date(settings.cloudLastSyncedAtMillis))
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { SubPageHeader(tr("云端加密同步（Web 互通）", "Cloud E2EE Sync", "クラウド暗号化同期"), onBack) }

        item {
            ChaoxiCard(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)) {
                Text(
                    tr("零知识主密钥信封 & 私钥恢复", "Zero-Knowledge Master Key & Recovery", "ゼロ知識マスターキー暗号化"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    tr(
                        "注册/登录后在手机本地自动生成主密钥并封装；平时直接登录即可自动解封同步，忘记登录密码时全网仅可通过注册恢复私钥（ZZRK-...）重置。",
                        "Login unwraps your local Master Key automatically. Only your offline Recovery Private Key can reset a forgotten password.",
                        "ログインでローカル暗号キーを自動復号。パスワード忘れ時はオフライン復旧秘密鍵でのみ再設定可能です。",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (settings.cloudLastSyncedVersion > 0L) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        tr(
                            "最近同步：云端 v${settings.cloudLastSyncedVersion}" + if (timeLabel.isNotBlank()) " · $timeLabel" else "",
                            "Last sync: v${settings.cloudLastSyncedVersion}" + if (timeLabel.isNotBlank()) " · $timeLabel" else "",
                            "最終同期: v${settings.cloudLastSyncedVersion}" + if (timeLabel.isNotBlank()) " · $timeLabel" else "",
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (uiState.cloudStatusText.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(uiState.cloudStatusText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                }
            }
        }

        if (!uiState.cloudNewRecoveryKey.isNullOrBlank()) {
            item {
                ChaoxiCard(containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            Text(
                                tr("请立即保存你的唯一恢复私钥", "Save Your Recovery Private Key", "復旧秘密鍵を今すぐ保管してください"),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Text(
                            tr(
                                "服务端不保存此私钥，忘记密码且丢失私钥将无人能找回账本：",
                                "The server never stores this key. If lost alongside your password, data cannot be recovered:",
                                "サーバーはこの鍵を保存しません。パスワードと併せて紛失すると復元不能です:",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                uiState.cloudNewRecoveryKey,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                        val copiedMsg = tr("已复制恢复私钥", "Recovery key copied", "コピーしました")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(uiState.cloudNewRecoveryKey))
                                    onNotify(copiedMsg)
                                },
                                modifier = Modifier.weight(1f),
                                shape = CircleShape,
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("复制私钥", "Copy", "コピー"))
                            }
                            Button(
                                onClick = onDismissRecoveryKey,
                                modifier = Modifier.weight(1f),
                                shape = CircleShape,
                            ) {
                                Text(tr("我已妥善保存", "Saved", "保管完了"))
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = syncMode == "account",
                    onClick = { syncMode = "account" },
                    label = { Text(tr("账号模式（推荐）", "Account (Recommended)", "アカウントモード")) },
                )
                FilterChip(
                    selected = syncMode == "token",
                    onClick = { syncMode = "token" },
                    label = { Text(tr("令牌直连（旧模式）", "Sync Token", "トークン直結")) },
                )
            }
        }

        item {
            ChaoxiCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it },
                            label = { Text(tr("云端服务器地址", "Server URL", "サーバー URL")) },
                            placeholder = { Text("https://your-domain.com") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        FilledTonalButton(
                            onClick = { onTestConnection(serverUrl) },
                            enabled = !uiState.isCloudSyncing && serverUrl.isNotBlank(),
                            shape = CircleShape,
                        ) {
                            Text(tr("测速", "Test", "テスト"))
                        }
                    }

                    if (syncMode == "account") {
                        if (uiState.cloudSessionToken.isBlank()) {
                            // Not logged in: show Login / Register(or Setup Admin) / Recover tabs
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (uiState.cloudInitialized == false) {
                                    FilterChip(
                                        selected = accountAction == "setup-admin",
                                        onClick = { accountAction = "setup-admin" },
                                        label = { Text("初始化管理员") },
                                    )
                                } else {
                                    FilterChip(
                                        selected = accountAction == "login",
                                        onClick = { accountAction = "login" },
                                        label = { Text("账号登录") },
                                    )
                                    if (uiState.cloudAllowRegistration) {
                                        FilterChip(
                                            selected = accountAction == "register",
                                            onClick = { accountAction = "register" },
                                            label = { Text("注册账号") },
                                        )
                                    }
                                    FilterChip(
                                        selected = accountAction == "recover",
                                        onClick = { accountAction = "recover" },
                                        label = { Text("忘记密码(私钥恢复)") },
                                    )
                                }
                            }

                            if (!uiState.cloudPending2faTicket.isNullOrBlank()) {
                                OutlinedTextField(
                                    value = twoFactorCode,
                                    onValueChange = { twoFactorCode = it },
                                    label = { Text("2FA 6位动态码 或 备用恢复码") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    onClick = { onSubmit2fa(serverUrl, twoFactorCode) },
                                    enabled = !uiState.isCloudSyncing && serverUrl.isNotBlank() && twoFactorCode.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = CircleShape,
                                ) {
                                    Text("提交 2FA 验证并解封")
                                }
                            } else if (accountAction == "recover") {
                                OutlinedTextField(
                                    value = username,
                                    onValueChange = { username = it },
                                    label = { Text("用户名") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = recoveryKeyInput,
                                    onValueChange = { recoveryKeyInput = it },
                                    label = { Text("注册时保存的恢复私钥 (ZZRK-...)") },
                                    placeholder = { Text("ZZRK-XXXXX-XXXXX-...") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                OutlinedTextField(
                                    value = recoveryNewPassword,
                                    onValueChange = { recoveryNewPassword = it },
                                    label = { Text("设置新登录密码 (至少 6 位)") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    onClick = {
                                        onRecoverPassword(serverUrl, username, recoveryKeyInput, recoveryNewPassword)
                                    },
                                    enabled = !uiState.isCloudSyncing && serverUrl.isNotBlank() && username.isNotBlank() && recoveryKeyInput.isNotBlank() && recoveryNewPassword.length >= 6,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = CircleShape,
                                ) {
                                    Text("用恢复私钥验证并重置密码")
                                }
                            } else {
                                OutlinedTextField(
                                    value = username,
                                    onValueChange = { username = it },
                                    label = { Text("用户名") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                if (accountAction == "register" || accountAction == "setup-admin") {
                                    OutlinedTextField(
                                        value = displayName,
                                        onValueChange = { displayName = it },
                                        label = { Text("显示昵称（可选）") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                OutlinedTextField(
                                    value = loginPassword,
                                    onValueChange = { loginPassword = it },
                                    label = { Text("登录密码 (至少 6 位)") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Button(
                                    onClick = {
                                        if (accountAction == "login") {
                                            onLoginAccount(serverUrl, username, loginPassword)
                                        } else {
                                            onRegisterAccount(
                                                serverUrl,
                                                username,
                                                displayName,
                                                loginPassword,
                                                accountAction == "setup-admin",
                                            )
                                        }
                                    },
                                    enabled = !uiState.isCloudSyncing && serverUrl.isNotBlank() && username.isNotBlank() && loginPassword.length >= 6,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = CircleShape,
                                ) {
                                    if (uiState.isCloudSyncing) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    Text(
                                        when (accountAction) {
                                            "setup-admin" -> "初始化管理员并生成恢复私钥"
                                            "register" -> "注册账号并生成恢复私钥"
                                            else -> "登录并自动解封主密钥"
                                        }
                                    )
                                }
                            }
                        } else {
                            // Logged in cleanly: show user card + vault selector + 1-tap sync
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "${if (uiState.cloudRole == "admin") "👑 管理员" else "👤 用户"}：${uiState.cloudDisplayName.ifBlank { uiState.cloudUsername }} (@${uiState.cloudUsername})",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            if (uiState.cloudHasKeyBundle && uiState.cloudPassphrase.isNotBlank()) {
                                                "统一主账本「$vaultId」· 新账目将自动实时同步"
                                            } else {
                                                "已连接账号 · 账本「$vaultId」"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    TextButton(onClick = onLogoutAccount) {
                                        Text("退出", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }

                            if (uiState.cloudVaultList.size > 1) {
                                Text(
                                    "检测到名下多个历史账本（可点击切换，或在 Web 端一键合并为唯一库）：",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    uiState.cloudVaultList.forEach { vid ->
                                        FilterChip(
                                            selected = vid == vaultId,
                                            onClick = { vaultId = vid },
                                            label = { Text(vid) },
                                        )
                                    }
                                }
                            }

                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    "改用自定义/旧版账本独立口令",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Switch(checked = useCustomOverridePass, onCheckedChange = { useCustomOverridePass = it })
                            }
                            if (useCustomOverridePass) {
                                OutlinedTextField(
                                    value = e2eePass,
                                    onValueChange = { e2eePass = it },
                                    label = { Text("自定义账本独立加密口令") },
                                    visualTransformation = PasswordVisualTransformation(),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            val syncPassArg = if (useCustomOverridePass) e2eePass else ""
                            Button(
                                onClick = { onPushSync(serverUrl, vaultId, "", syncPassArg) },
                                enabled = !uiState.isCloudSyncing && serverUrl.isNotBlank() && vaultId.trim().length >= 3,
                                modifier = Modifier.fillMaxWidth(),
                                shape = CircleShape,
                            ) {
                                if (uiState.isCloudSyncing) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    Spacer(Modifier.width(8.dp))
                                } else {
                                    Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(tr("加密推送并双向合并同步", "Push & Merge E2EE Sync", "暗号化アップロード & 双方向同期"))
                            }

                            OutlinedButton(
                                onClick = { onPullSync(serverUrl, vaultId, "", syncPassArg) },
                                enabled = !uiState.isCloudSyncing && serverUrl.isNotBlank() && vaultId.trim().length >= 3,
                                modifier = Modifier.fillMaxWidth(),
                                shape = CircleShape,
                            ) {
                                Text(tr("从云端拉取并合并到手机", "Pull & Merge from Cloud", "クラウドから取得してマージ"))
                            }
                        }
                    } else {
                        // Classic Sync Token Mode
                        OutlinedTextField(
                            value = vaultId,
                            onValueChange = { vaultId = it },
                            label = { Text(tr("账本 ID (Vault ID)", "Vault ID", "台帳 ID")) },
                            placeholder = { Text("my-ledger") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = syncToken,
                            onValueChange = { syncToken = it },
                            label = { Text(tr("访问令牌 (Sync Token，至少 4 位)", "Sync Access Token (4+ chars)", "アクセストークン")) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = e2eePass,
                            onValueChange = { e2eePass = it },
                            label = { Text(tr("端到端加密口令（留空则沿用当前保险库口令）", "E2EE Passphrase (optional, defaults to vault passphrase)", "暗号化パスコード（空欄でボールト口令を使用）")) },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { onSaveConfig(serverUrl, vaultId, syncToken, e2eePass) },
                                modifier = Modifier.weight(1f),
                                shape = CircleShape,
                            ) {
                                Text(tr("保存配置", "Save", "保存"))
                            }
                            FilledTonalButton(
                                onClick = { onTestConnection(serverUrl) },
                                enabled = !uiState.isCloudSyncing && serverUrl.isNotBlank(),
                                modifier = Modifier.weight(1f),
                                shape = CircleShape,
                            ) {
                                Text(tr("测试连接", "Test", "接続テスト"))
                            }
                        }

                        Button(
                            onClick = { onPushSync(serverUrl, vaultId, syncToken, e2eePass) },
                            enabled = !uiState.isCloudSyncing && serverUrl.isNotBlank() && syncToken.length >= 4,
                            modifier = Modifier.fillMaxWidth(),
                            shape = CircleShape,
                        ) {
                            if (uiState.isCloudSyncing) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                            } else {
                                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(tr("加密推送并双向合并同步", "Push & Merge E2EE Sync", "暗号化アップロード & 双方向同期"))
                        }

                        OutlinedButton(
                            onClick = { onPullSync(serverUrl, vaultId, syncToken, e2eePass) },
                            enabled = !uiState.isCloudSyncing && serverUrl.isNotBlank() && syncToken.length >= 4,
                            modifier = Modifier.fillMaxWidth(),
                            shape = CircleShape,
                        ) {
                            Text(tr("从云端拉取并合并到手机", "Pull & Merge from Cloud", "クラウドから取得してマージ"))
                        }
                    }
                }
            }
        }
    }
}
