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
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aline.jier.jier.ai.LocalAiModel
import com.aline.jier.jier.ai.ModelDownloadStatus
import com.aline.jier.jier.ai.PendingChatAction
import com.aline.jier.jier.ai.TransactionDraft
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.ChatLink
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerAiMessage
import com.aline.jier.jier.model.tr
import com.aline.jier.jier.ui.ChaoxiUiState
import com.aline.jier.jier.ui.components.ChaoxiCard
import com.aline.jier.jier.ui.components.ChaoxiTab
import com.aline.jier.jier.ui.components.WavyMeter
import com.aline.jier.jier.ui.theme.LocalMaskAmounts
import com.aline.jier.jier.ui.theme.tabular
import java.time.format.DateTimeFormatter

@Composable
fun AskAiScreen(
    uiState: ChaoxiUiState,
    aiModelReady: Boolean,
    activeInstalledModel: LocalAiModel? = null,
    onSendQuestion: (String) -> Unit,
    onToggleDraft: (String) -> Unit,
    onUpdateDraft: (TransactionDraft) -> Unit,
    onConfirmAction: () -> Unit,
    onDismissAction: () -> Unit,
    onClearChat: () -> Unit,
    onOpenModelSettings: () -> Unit,
    onStartModelDownload: (LocalAiModel) -> Unit,
    onOpenLink: (ChatLink) -> Unit,
) {
    val context = LocalContext.current
    val book = uiState.book
    val selectedModel = LocalAiModel.byId(book.settings.localAiModelId)
    val activeModel = if (aiModelReady && activeInstalledModel != null) activeInstalledModel else selectedModel
    val downloadStatus = uiState.downloadStatuses[selectedModel.id] ?: ModelDownloadStatus(selectedModel.id)
    val messages = book.aiMessages
    val listState = rememberLazyListState()

    var inputText by rememberSaveable { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    val recognizer = remember {
        runCatching {
            if (SpeechRecognizer.isRecognitionAvailable(context)) SpeechRecognizer.createSpeechRecognizer(context) else null
        }.getOrNull()
    }
    DisposableEffect(recognizer) {
        onDispose { runCatching { recognizer?.destroy() } }
    }

    fun startMic() {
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
                    if (spoken.isNotBlank()) inputText = spoken
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val spoken = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (spoken.isNotBlank()) inputText = spoken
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

    val audioPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) startMic()
    }

    LaunchedEffect(messages.size, uiState.aiPendingAction, uiState.aiQueryLoading) {
        val targetIdx = (messages.size + (if (uiState.aiPendingAction != null) 1 else 0)).coerceAtLeast(0)
        if (targetIdx > 0) {
            runCatching { listState.animateScrollToItem(targetIdx - 1) }
        }
    }

    val density = LocalDensity.current
    val imeBottom = WindowInsets.ime.getBottom(density)
    val navBottom = WindowInsets.navigationBars.getBottom(density)
    val imeOpen = imeBottom > navBottom
    val composerBottomPad by animateDpAsState(
        targetValue = if (imeOpen) 8.dp else 84.dp,
        animationSpec = tween(180),
        label = "composerBottomPad",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding(),
    ) {
        // Header (PennyWise style with Offline Pill Badge)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = tr("问 AI · 账本助手", "Ask AI · Ledger Assistant", "AI に聞く · 家計簿アシスタント"),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.clickable(onClick = onOpenModelSettings),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            Icons.Default.Flight,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = if (aiModelReady) {
                                tr("离线运行 · ${activeModel.name}", "Offline Ready · ${activeModel.name}", "オフライン稼働 · ${activeModel.name}")
                            } else {
                                tr("本地规则引擎在线 · 点击装Gemma", "Rule Engine Ready · Tap to get Gemma", "ローカルルール稼働中・AIモデル導入")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Row {
                IconButton(onClick = onOpenModelSettings) {
                    Icon(Icons.Default.Tune, contentDescription = "模型设置与自检")
                }
                if (messages.isNotEmpty()) {
                    IconButton(onClick = { confirmClear = true }) {
                        Icon(Icons.Default.DeleteSweep, contentDescription = "清空对话")
                    }
                }
            }
        }

        // Chat List
        LazyColumn(
            state = listState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (messages.isEmpty()) {
                item {
                    ChaoxiCard(
                        shape = MaterialTheme.shapes.extraLarge,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                        contentPadding = 20.dp,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(
                                modifier = Modifier.size(40.dp),
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                                }
                            }
                            Column {
                                Text(tr("我是你的本地隐私财务助手", "Your Private Local Finance Assistant", "端末内プライベート家計アシスタント"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(tr("账本数据不离开手机 · 算法算数字，AI 懂人话", "Data stays on device · Exact math & natural AI", "データは端末外に出ず安全・正確な計算とAI理解"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Text(
                            text = tr(
                                "你可以直接问：\n• 「这个月在餐饮花了多少？」\n• 「对比上个月呢？」\n• 「预算还剩多少，每天能花多少？」\n• 「帮我记一笔今天午饭花了35元」\n• 「把刚才那笔星巴克改成餐饮」",
                                "Try asking:\n• \"How much did I spend on food this month?\"\n• \"Compare with last month\"\n• \"How much budget is left per day?\"\n• \"Log lunch 35 yuan today\"\n• \"Change Starbucks category to Food\"",
                                "質問例：\n• 「今月の食費はいくら？」\n• 「先月と比べると？」\n• 「残り予算と1日あたりの目安は？」\n• 「今日のランチ35元を記録して」\n• 「スターバックスを食費に変更」",
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        if (!aiModelReady) {
                            Spacer(Modifier.height(12.dp))
                            if (downloadStatus.isActive) {
                                Text(downloadStatus.statusSummary(), style = MaterialTheme.typography.labelMedium)
                                Spacer(Modifier.height(6.dp))
                                WavyMeter(
                                    fraction = downloadStatus.progressFraction,
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                )
                            } else {
                                OutlinedButton(
                                    onClick = { onStartModelDownload(selectedModel) },
                                    shape = CircleShape,
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("下载 ${selectedModel.title}（可选，提升复杂问法）")
                                }
                            }
                        }
                    }
                }
            }

            items(messages, key = { it.id }) { msg ->
                ChatBubble(message = msg, onOpenLink = onOpenLink)
            }

            // Inline Interactive Review Card (PennyWise AddReviewCard style!)
            uiState.aiPendingAction?.let { action ->
                item(key = "pending_action") {
                    AiPendingActionCard(
                        action = action,
                        settings = book.settings,
                        onToggleDraft = onToggleDraft,
                        onUpdateDraft = onUpdateDraft,
                        onConfirm = onConfirmAction,
                        onDismiss = onDismissAction,
                    )
                }
            }

            if (uiState.aiQueryLoading) {
                item(key = "typing") {
                    val pulseTransition = rememberInfiniteTransition(label = "aiWarmingPulse")
                    val pulseScale by pulseTransition.animateFloat(
                        initialValue = 0.78f,
                        targetValue = 1.25f,
                        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
                        label = "pulseScale",
                    )
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .scale(pulseScale)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                            Text(
                                text = if (aiModelReady) {
                                    tr(
                                        "检索真实账本 · Gemma首字预热中…",
                                        "Grounding ledger · Warming Gemma…",
                                        "家計簿照合中・Gemma 準備中…",
                                    )
                                } else {
                                    tr(
                                        "正在本地秒算账本…",
                                        "Computing locally…",
                                        "ローカル集計中…",
                                    )
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        // Suggestions Strip + Composer Pill
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))
                .padding(bottom = composerBottomPad),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                uiState.aiSuggestions.forEach { sug ->
                    AssistChip(
                        onClick = { if (!uiState.aiQueryLoading) onSendQuestion(sug.prompt) },
                        label = { Text(sug.label) },
                        shape = CircleShape,
                    )
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                tonalElevation = 1.dp,
            ) {
                Row(
                    modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("提问消费、预算，或直接说“午饭35”…") },
                        maxLines = 3,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (inputText.isNotBlank() && !uiState.aiQueryLoading) {
                                    val q = inputText
                                    inputText = ""
                                    onSendQuestion(q)
                                }
                            }
                        ),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                    )
                    IconButton(
                        onClick = {
                            if (isListening) {
                                recognizer?.stopListening()
                                isListening = false
                            } else {
                                val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED
                                if (ok) startMic() else audioPerm.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = "语音提问",
                            tint = if (isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    FilledIconButton(
                        onClick = {
                            val q = inputText
                            inputText = ""
                            onSendQuestion(q)
                        },
                        enabled = inputText.isNotBlank() && !uiState.aiQueryLoading,
                        modifier = Modifier.size(42.dp),
                    ) {
                        Icon(Icons.Default.ArrowUpward, contentDescription = "发送")
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清空对话记录？") },
            text = { Text("只清除 AI 对话记录与上下文，不会删除账本流水。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClearChat()
                }) { Text("清空") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun ChatBubble(
    message: LedgerAiMessage,
    onOpenLink: (ChatLink) -> Unit,
) {
    val isUser = message.role == "user"
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = if (isUser) Alignment.End else Alignment.Start,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (!isUser) {
                Surface(
                    modifier = Modifier.size(30.dp),
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            Icons.Default.AutoAwesome,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
            Surface(
                modifier = Modifier.widthIn(max = 310.dp),
                shape = RoundedCornerShape(
                    topStart = if (isUser) 20.dp else 6.dp,
                    topEnd = if (isUser) 6.dp else 20.dp,
                    bottomStart = 20.dp,
                    bottomEnd = 20.dp,
                ),
                color = if (isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = if (isUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                border = if (!isUser) BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)) else null,
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    if (!isUser && message.brainNote.isNotBlank()) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.1f),
                            modifier = Modifier.padding(bottom = 6.dp),
                        ) {
                            Text(
                                text = "🧠 ${message.brainNote}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Text(text = message.text, style = MaterialTheme.typography.bodyMedium)
                    val timeStr = runCatching {
                        java.time.Instant.parse(message.createdAt)
                            .atZone(java.time.ZoneId.systemDefault())
                            .format(DateTimeFormatter.ofPattern("HH:mm"))
                    }.getOrDefault("")
                    if (timeStr.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (isUser) timeStr else "$timeStr · ${if (message.usedRuleFastPath) "⚡ 本地秒算" else "✦ Gemma 推理"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isUser) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f)
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (!isUser && message.links.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.padding(start = 38.dp).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                message.links.forEach { link ->
                    AssistChip(
                        onClick = { onOpenLink(link) },
                        label = { Text(link.label) },
                        trailingIcon = {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp))
                        },
                        shape = CircleShape,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiPendingActionCard(
    action: PendingChatAction,
    settings: com.aline.jier.jier.model.VaultSettings,
    onToggleDraft: (String) -> Unit,
    onUpdateDraft: (TransactionDraft) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val masked = LocalMaskAmounts.current
    var editingDraft by remember { mutableStateOf<TransactionDraft?>(null) }

    ChaoxiCard(
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
    ) {
        val fg = MaterialTheme.colorScheme.onTertiaryContainer
        when (action) {
            is PendingChatAction.Add -> {
                Text("AI 记账草稿（需你确认）", style = MaterialTheme.typography.labelMedium, color = fg)
                Spacer(Modifier.height(6.dp))
                action.drafts.forEach { d ->
                    val cat = AppCategories.byId(d.categoryId, settings)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = d.selected, onCheckedChange = { onToggleDraft(d.id) })
                        Column(modifier = Modifier.weight(1f)) {
                            Text("${cat.emoji} ${d.title}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = fg)
                            Text("${d.type.label} · ${cat.name} · ${d.occurredDate}", style = MaterialTheme.typography.bodySmall, color = fg.copy(alpha = 0.8f))
                        }
                        Text(
                            text = Currencies.of(d.currency).format(d.amount, masked = masked),
                            style = MaterialTheme.typography.titleMedium.tabular(),
                            fontWeight = FontWeight.Bold,
                            color = fg,
                        )
                        IconButton(onClick = { editingDraft = d }) {
                            Icon(Icons.Default.Edit, contentDescription = "修改草稿", tint = fg, modifier = Modifier.size(18.dp))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                val chosenCount = action.drafts.count { it.selected }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f), shape = CircleShape) {
                        Text("取消")
                    }
                    Button(
                        onClick = onConfirm,
                        enabled = chosenCount > 0,
                        modifier = Modifier.weight(1f),
                        shape = CircleShape,
                    ) {
                        Text("确认写入 ($chosenCount)")
                    }
                }
            }
            is PendingChatAction.UpdateCategory -> {
                Text("AI 修改分类确认", style = MaterialTheme.typography.labelMedium, color = fg)
                Spacer(Modifier.height(6.dp))
                Text(
                    "将「${action.entry.title.ifBlank { action.entry.merchant }}」改为「${AppCategories.byId(action.newCategoryId, settings).name}」",
                    style = MaterialTheme.typography.bodyMedium,
                    color = fg,
                )
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f), shape = CircleShape) { Text("取消") }
                    Button(onClick = onConfirm, modifier = Modifier.weight(1f), shape = CircleShape) { Text("确认修改") }
                }
            }
            is PendingChatAction.Delete -> {
                Text("AI 删除确认", style = MaterialTheme.typography.labelMedium, color = fg)
                Spacer(Modifier.height(6.dp))
                Text(
                    "确认删除「${action.entry.title.ifBlank { action.entry.merchant }}」(${Currencies.of(action.entry.currency).format(action.entry.amount, masked = masked)})？",
                    style = MaterialTheme.typography.bodyMedium,
                    color = fg,
                )
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f), shape = CircleShape) { Text("保留") }
                    Button(onClick = onConfirm, modifier = Modifier.weight(1f), shape = CircleShape) { Text("确认删除") }
                }
            }
        }
    }

    editingDraft?.let { draft ->
        var title by remember { mutableStateOf(draft.title) }
        var amountStr by remember { mutableStateOf(draft.amount.toString()) }
        var catId by remember { mutableStateOf(draft.categoryId) }
        var type by remember { mutableStateOf(draft.type) }

        AlertDialog(
            onDismissRequest = { editingDraft = null },
            title = { Text("修改草稿") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("标题") }, singleLine = true)
                    OutlinedTextField(
                        value = amountStr,
                        onValueChange = { amountStr = it },
                        label = { Text("金额") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(EntryType.expense, EntryType.income).forEach { t ->
                            FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) })
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (if (type == EntryType.income) AppCategories.incomeCategories(settings) else AppCategories.expenseCategories(settings)).forEach { c ->
                            FilterChip(selected = catId == c.id, onClick = { catId = c.id }, label = { Text("${c.emoji}${c.name}") })
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val amt = amountStr.toDoubleOrNull() ?: draft.amount
                    onUpdateDraft(draft.copy(title = title.ifBlank { draft.title }, amount = amt, categoryId = catId, type = type))
                    editingDraft = null
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { editingDraft = null }) { Text("取消") }
            },
        )
    }
}
