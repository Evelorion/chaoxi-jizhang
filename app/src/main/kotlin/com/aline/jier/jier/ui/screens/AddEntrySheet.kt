package com.aline.jier.jier.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.aline.jier.jier.engine.LocationEngine
import com.aline.jier.jier.engine.NlpParser
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.AppCategory
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.CustomCategory
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.ExpenseMood
import com.aline.jier.jier.model.FavoriteLocation
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.LocationTrackingMode
import com.aline.jier.jier.model.PaymentChannel
import com.aline.jier.jier.model.localizedLabel
import com.aline.jier.jier.model.localizedName
import com.aline.jier.jier.model.tr
import com.aline.jier.jier.ui.components.ChaoxiCard
import com.aline.jier.jier.ui.components.ChaoxiFilterPill
import com.aline.jier.jier.ui.components.CustomCategoryCreatorDialog
import com.aline.jier.jier.ui.theme.expenseColor
import com.aline.jier.jier.ui.theme.incomeColor
import com.aline.jier.jier.ui.theme.isAppInDarkTheme
import com.aline.jier.jier.ui.theme.tabular
import com.aline.jier.jier.ui.theme.transferColor
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddEntrySheet(
    initialEntry: LedgerEntry? = null,
    startInVoiceMode: Boolean = false,
    locationMode: LocationTrackingMode,
    favorites: List<FavoriteLocation>,
    locationEngine: LocationEngine,
    customCategories: List<CustomCategory> = emptyList(),
    onAddCustomCategory: ((CustomCategory) -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (LedgerEntry) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isDark = isAppInDarkTheme()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var voiceMode by rememberSaveable { mutableStateOf(startInVoiceMode && initialEntry == null) }
    var voiceInputText by rememberSaveable { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }

    var entryType by rememberSaveable { mutableStateOf(initialEntry?.type ?: EntryType.expense) }
    var amountText by rememberSaveable {
        mutableStateOf(initialEntry?.amount?.takeIf { it > 0 }?.toString().orEmpty())
    }
    var currencyCode by rememberSaveable { mutableStateOf(initialEntry?.currency ?: "CNY") }
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var categoryId by rememberSaveable { mutableStateOf(initialEntry?.categoryId ?: "food") }
    var title by rememberSaveable { mutableStateOf(initialEntry?.title.orEmpty()) }
    var merchant by rememberSaveable { mutableStateOf(initialEntry?.merchant.orEmpty()) }
    var channel by rememberSaveable { mutableStateOf(initialEntry?.channel ?: PaymentChannel.wechatPay) }
    var mood by rememberSaveable { mutableStateOf(initialEntry?.mood ?: ExpenseMood.none) }
    var tagsText by rememberSaveable { mutableStateOf(initialEntry?.tags?.joinToString(", ").orEmpty()) }
    var note by rememberSaveable { mutableStateOf(initialEntry?.note.orEmpty()) }
    var locationInfo by rememberSaveable { mutableStateOf(initialEntry?.locationInfo.orEmpty()) }
    var latitude by rememberSaveable { mutableStateOf(initialEntry?.latitude) }
    var longitude by rememberSaveable { mutableStateOf(initialEntry?.longitude) }
    var dateOffsetDays by rememberSaveable { mutableStateOf(0L) }
    var showMoreOptions by rememberSaveable { mutableStateOf(initialEntry != null) }
    var showCreateCategory by remember { mutableStateOf(false) }

    val recognizer = remember {
        runCatching {
            if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context) else null
        }.getOrNull()
    }
    DisposableEffect(recognizer) {
        onDispose { runCatching { recognizer?.destroy() } }
    }

    fun startVoiceRecognition() {
        val activeRecognizer = recognizer ?: return
        runCatching {
            isListening = true
            activeRecognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { isListening = false }
                override fun onError(error: Int) { isListening = false }
                override fun onResults(results: Bundle?) {
                    isListening = false
                    val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) voiceInputText = spoken
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val spoken = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) voiceInputText = spoken
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            }
            activeRecognizer.startListening(intent)
        }.onFailure {
            isListening = false
        }
    }

    val audioPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceRecognition()
    }

    val parsedVoice = remember(voiceInputText) { NlpParser.parse(voiceInputText) }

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
                .padding(horizontal = 20.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header + Segmented Entry Type Switcher + Voice Mode Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (initialEntry == null) tr("记一笔", "Add Entry", "記録する") else tr("编辑流水", "Edit Entry", "明細編集"),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                if (initialEntry == null) {
                    Surface(
                        onClick = { voiceMode = !voiceMode },
                        shape = CircleShape,
                        color = if (voiceMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(
                            width = 0.7.dp,
                            color = if (voiceMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp),
                                tint = if (voiceMode) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = if (voiceMode) tr("返回手动", "Manual", "手動へ") else tr("语音速记", "Voice", "音声入力"),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (voiceMode) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            if (voiceMode) {
                OutlinedTextField(
                    value = voiceInputText,
                    onValueChange = { voiceInputText = it },
                    label = { Text("说出或输入一句话，例如“昨天在星巴克喝拿铁38块”") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    shape = RoundedCornerShape(18.dp),
                )

                FilledTonalButton(
                    onClick = {
                        if (isListening) {
                            runCatching { recognizer?.stopListening() }
                            isListening = false
                        } else {
                            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                            if (granted) startVoiceRecognition()
                            else audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                ) {
                    Icon(if (isListening) Icons.Default.Stop else Icons.Default.Mic, contentDescription = null)
                    Spacer(Modifier.size(6.dp))
                    Text(if (isListening) "点击停止录音" else "按住说话 / 语音识别")
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("午饭35", "打车15块", "星巴克38", "收入5000", "超市水果68", "奶茶12块").forEach { sample ->
                        ChaoxiFilterPill(label = sample, selected = voiceInputText == sample, onClick = { voiceInputText = sample })
                    }
                }

                if (voiceInputText.isNotBlank()) {
                    val previewCat = AppCategories.byId(parsedVoice.categoryId)
                    ChaoxiCard(
                        shape = RoundedCornerShape(20.dp),
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                    ) {
                        Text("智能解析预览", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (parsedVoice.isComplete) {
                                "${if (parsedVoice.isIncome) "收入" else "支出"} · ${Currencies.cny.format(parsedVoice.amount ?: 0.0)} · ${previewCat.emoji} ${previewCat.name}"
                            } else "未识别到金额，请补充数字或切换到手动模式",
                            style = MaterialTheme.typography.titleMedium.tabular(),
                            fontWeight = FontWeight.Bold,
                        )
                        if (parsedVoice.merchant.isNotBlank() || parsedVoice.item.isNotBlank()) {
                            Text(
                                text = "商户：${parsedVoice.merchant.ifBlank { "无" }} · 内容：${parsedVoice.item.ifBlank { "无" }}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            parsedVoice.amount?.let { amountText = it.toString() }
                            if (parsedVoice.merchant.isNotBlank()) merchant = parsedVoice.merchant
                            if (parsedVoice.item.isNotBlank() || parsedVoice.merchant.isNotBlank()) {
                                title = listOf(parsedVoice.merchant, parsedVoice.item).filter { it.isNotBlank() }.joinToString(" ")
                            }
                            parsedVoice.categoryId?.let { categoryId = it }
                            entryType = if (parsedVoice.isIncome) EntryType.income else EntryType.expense
                            voiceMode = false
                        },
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = CircleShape,
                    ) { Text("微调明细") }

                    Button(
                        onClick = {
                            val amt = parsedVoice.amount ?: return@Button
                            val cat = AppCategories.byId(parsedVoice.categoryId)
                            val finalTitle = listOf(parsedVoice.merchant, parsedVoice.item)
                                .filter { it.isNotBlank() }
                                .joinToString(" ")
                                .ifBlank { cat.name }
                            onSave(
                                LedgerEntry(
                                    title = finalTitle,
                                    merchant = parsedVoice.merchant.ifBlank { finalTitle },
                                    amount = amt,
                                    currency = "CNY",
                                    type = if (parsedVoice.isIncome) EntryType.income else EntryType.expense,
                                    categoryId = cat.id,
                                    occurredAt = (parsedVoice.date?.atZone(ZoneId.systemDefault())?.toInstant() ?: Instant.now()).toString(),
                                    note = voiceInputText,
                                    tags = listOf("语音速记"),
                                )
                            )
                        },
                        enabled = parsedVoice.isComplete,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = CircleShape,
                    ) { Text("立即记账") }
                }
            } else {
                // Sleek Type Segmented Strip
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        EntryType.entries.forEach { t ->
                            val selected = entryType == t
                            val typeAccent = when (t) {
                                EntryType.expense -> MaterialTheme.colorScheme.expenseColor
                                EntryType.income -> MaterialTheme.colorScheme.incomeColor
                                EntryType.transfer -> MaterialTheme.colorScheme.transferColor
                            }
                            Surface(
                                onClick = {
                                    entryType = t
                                    categoryId = when (t) {
                                        EntryType.expense -> if (AppCategories.expenseCategories.any { it.id == categoryId }) categoryId else "food"
                                        EntryType.income -> if (AppCategories.incomeCategories.any { it.id == categoryId }) categoryId else "salary"
                                        EntryType.transfer -> "transfer"
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) MaterialTheme.colorScheme.surfaceContainerLowest else Color.Transparent,
                                shadowElevation = if (selected) 2.dp else 0.dp,
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(modifier = Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        text = t.localizedLabel(),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) typeAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }

                // Oversized Hero Amount Card
                val curInfo = Currencies.of(currencyCode)
                val typeColor = when (entryType) {
                    EntryType.expense -> MaterialTheme.colorScheme.expenseColor
                    EntryType.income -> MaterialTheme.colorScheme.incomeColor
                    EntryType.transfer -> MaterialTheme.colorScheme.transferColor
                }
                Surface(
                    shape = RoundedCornerShape(22.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, typeColor.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box {
                                Surface(
                                    onClick = { showCurrencyMenu = true },
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("${curInfo.code} ${curInfo.symbol}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                        Icon(Icons.Default.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(16.dp))
                                    }
                                }
                                DropdownMenu(expanded = showCurrencyMenu, onDismissRequest = { showCurrencyMenu = false }) {
                                    Currencies.catalog.forEach { c ->
                                        DropdownMenuItem(
                                            text = { Text("${c.code} · ${c.label} (${c.symbol})") },
                                            onClick = {
                                                currencyCode = c.code
                                                showCurrencyMenu = false
                                            },
                                        )
                                    }
                                }
                            }
                            BasicTextField(
                                value = amountText,
                                onValueChange = { amountText = it },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                cursorBrush = SolidColor(typeColor),
                                textStyle = MaterialTheme.typography.displaySmall.tabular().copy(
                                    color = typeColor,
                                    fontWeight = FontWeight.Bold,
                                ),
                                modifier = Modifier.weight(1f),
                                decorationBox = { inner ->
                                    Box {
                                        if (amountText.isEmpty()) {
                                            Text(
                                                "0.00",
                                                style = MaterialTheme.typography.displaySmall.tabular(),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f),
                                            )
                                        }
                                        inner()
                                    }
                                },
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf("10", "20", "35", "50", "100", "200").forEach { quick ->
                                ChaoxiFilterPill(
                                    label = "${curInfo.symbol}$quick",
                                    selected = amountText == quick,
                                    onClick = { amountText = quick },
                                )
                            }
                        }
                    }
                }

                // Clean 4-Column Category Grid (Built-in + User Custom + "+ 自定义" action)
                val customForType = remember(customCategories, entryType) {
                    customCategories.filter { it.type == entryType }.map { it.toAppCategory() }
                }
                val categories: List<AppCategory?> = when (entryType) {
                    EntryType.expense -> AppCategories.builtin.filter { it.type == EntryType.expense } + customForType +
                        if (onAddCustomCategory != null) listOf(null) else emptyList()
                    EntryType.income -> AppCategories.builtin.filter { it.type == EntryType.income } + customForType +
                        if (onAddCustomCategory != null) listOf(null) else emptyList()
                    EntryType.transfer -> listOf(AppCategories.byId("transfer"))
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tr("选择分类", "Category", "カテゴリ"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    categories.chunked(4).forEach { rowCats ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            rowCats.forEach { cat ->
                                if (cat == null) {
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        onClick = { showCreateCategory = true },
                                        shape = RoundedCornerShape(16.dp),
                                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                        border = BorderStroke(
                                            width = 0.8.dp,
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                        ),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text("➕", fontSize = 20.sp)
                                            Text(
                                                text = tr("自定义", "Custom", "カスタム"),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                } else {
                                    val selected = categoryId == cat.id
                                    val catColor = Color(cat.colorHex)
                                    Surface(
                                        modifier = Modifier.weight(1f),
                                        onClick = { categoryId = cat.id },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (selected) catColor.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerLow,
                                        border = BorderStroke(
                                            width = if (selected) 1.3.dp else 0.6.dp,
                                            color = if (selected) catColor else MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.45f),
                                        ),
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Text(cat.emoji, fontSize = 20.sp)
                                            Text(
                                                text = cat.localizedName(),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                            }
                            repeat(4 - rowCats.size) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                // Grouped Merchant + Title Card (borderless inputs separated by hairline)
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.2f else 0.45f)),
                ) {
                    Column {
                        TextField(
                            value = merchant,
                            onValueChange = { merchant = it },
                            placeholder = { Text("商户 / 交易对象（如 星巴克）", style = MaterialTheme.typography.bodyMedium) },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        HorizontalDivider(
                            thickness = 0.6.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                        TextField(
                            value = title,
                            onValueChange = { title = it },
                            placeholder = { Text("用途标题（如 麦当劳 午餐，可留空）", style = MaterialTheme.typography.bodyMedium) },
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
                }

                // Expandable Secondary Details (keeps sheet super clean by default!)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { showMoreOptions = !showMoreOptions },
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "更多细节（${channel.label} · ${if (dateOffsetDays == 0L) "今天" else if (dateOffsetDays == -1L) "昨天" else "前天"}）",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Icon(
                            Icons.Default.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp).rotate(if (showMoreOptions) 180f else 0f),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                AnimatedVisibility(visible = showMoreOptions) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("支付渠道", style = MaterialTheme.typography.labelLarge)
                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            PaymentChannel.entries.forEach { ch ->
                                ChaoxiFilterPill(label = ch.label, selected = channel == ch, onClick = { channel = ch })
                            }
                        }

                        if (initialEntry == null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(0L to "今天", -1L to "昨天", -2L to "前天").forEach { (offset, label) ->
                                    ChaoxiFilterPill(label = label, selected = dateOffsetDays == offset, onClick = { dateOffsetDays = offset })
                                }
                            }
                        }

                        if (entryType == EntryType.expense) {
                            Text("消费心情", style = MaterialTheme.typography.labelLarge)
                            Row(
                                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ExpenseMood.entries.forEach { m ->
                                    ChaoxiFilterPill(label = "${m.emoji} ${m.label}", selected = mood == m, onClick = { mood = m })
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = locationInfo,
                                onValueChange = { locationInfo = it },
                                label = { Text("消费位置") },
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.weight(1f),
                            )
                            FilledTonalButton(
                                onClick = {
                                    scope.launch {
                                        val resolved = locationEngine.resolveCurrentLocation(
                                            if (locationMode == LocationTrackingMode.off) LocationTrackingMode.foregroundLazy else locationMode,
                                            favorites,
                                        )
                                        if (resolved != null) {
                                            locationInfo = resolved.label
                                            latitude = resolved.latitude
                                            longitude = resolved.longitude
                                            resolved.matchedFavorite?.let { fav ->
                                                if (title.isBlank() && fav.defaultTitle.isNotBlank()) title = fav.defaultTitle
                                                if (amountText.isBlank() && fav.defaultAmount != null) amountText = fav.defaultAmount.toString()
                                            }
                                        }
                                    }
                                },
                                shape = CircleShape,
                            ) {
                                Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.size(4.dp))
                                Text("定位")
                            }
                        }

                        OutlinedTextField(
                            value = tagsText,
                            onValueChange = { tagsText = it },
                            label = { Text("标签（逗号分隔）") },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = note,
                            onValueChange = { note = it },
                            label = { Text("备注") },
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }

                val amtValue = amountText.toDoubleOrNull()
                Button(
                    onClick = {
                        val validAmt = amtValue ?: return@Button
                        val cat = AppCategories.byId(categoryId)
                        val occurred = initialEntry?.occurredAt ?: LocalDate.now()
                            .plusDays(dateOffsetDays)
                            .atTime(12, 0)
                            .atZone(ZoneId.systemDefault())
                            .toInstant()
                            .toString()
                        val tags = tagsText.split(",", "，").map { it.trim() }.filter { it.isNotBlank() }
                        onSave(
                            (initialEntry ?: LedgerEntry(id = UUID.randomUUID().toString())).copy(
                                title = title.ifBlank { merchant.ifBlank { cat.name } },
                                merchant = merchant,
                                amount = validAmt,
                                currency = currencyCode,
                                type = entryType,
                                categoryId = categoryId,
                                channel = channel,
                                mood = mood,
                                locationInfo = locationInfo,
                                latitude = latitude,
                                longitude = longitude,
                                tags = tags,
                                note = note,
                                occurredAt = occurred,
                            )
                        )
                    },
                    enabled = amtValue != null && amtValue > 0,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp).height(50.dp),
                    shape = CircleShape,
                ) {
                    Text(if (initialEntry == null) tr("保存入账", "Save Entry", "保存する") else tr("保存修改", "Save Changes", "変更を保存"), fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showCreateCategory && onAddCustomCategory != null) {
        CustomCategoryCreatorDialog(
            defaultType = if (entryType == EntryType.income) EntryType.income else EntryType.expense,
            onDismiss = { showCreateCategory = false },
            onSave = { created ->
                onAddCustomCategory(created)
                entryType = created.type
                categoryId = created.id
                showCreateCategory = false
            },
        )
    }
}
