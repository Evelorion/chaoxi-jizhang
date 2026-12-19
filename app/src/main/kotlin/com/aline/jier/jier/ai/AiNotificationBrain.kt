package com.aline.jier.jier.ai

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.aline.jier.jier.AutoCaptureStore
import com.aline.jier.jier.CaptureLinking
import com.aline.jier.jier.LedgerCapture
import com.aline.jier.jier.MoneyParser
import com.aline.jier.jier.NotificationParser
import com.aline.jier.jier.NotificationPromoFilter
import com.aline.jier.jier.RawNotification
import com.aline.jier.jier.SourceRegistry
import com.aline.jier.jier.engine.AiCaptureFields
import com.aline.jier.jier.engine.ClassificationEngine
import com.aline.jier.jier.engine.DevicePowerPolicy
import com.aline.jier.jier.engine.DrainExecutionPlan
import com.aline.jier.jier.engine.MerchantCanonicalizer
import com.aline.jier.jier.engine.RuleClassificationVerdict
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.CaptureTemplate
import com.aline.jier.jier.model.CategorizationRule
import com.aline.jier.jier.model.CustomCategory
import com.aline.jier.jier.model.DEFAULT_AI_CAPTURE_SPEC
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.ExpenseMood
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.VaultSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import kotlin.math.min

/**
 * 脱敏后的大脑运行上下文快照（不含金额和账本明细，可在账本锁定时安全供后台服务使用）。
 */
@Serializable
data class BrainContextSnapshot(
    val autoCaptureEnabled: Boolean = true,
    val localAiModelId: String = "gemma-4-e2b-q4",
    val aiCaptureSpec: String = DEFAULT_AI_CAPTURE_SPEC,
    val defaultExpenseCategoryId: String = "daily",
    val customRules: List<CategorizationRule> = emptyList(),
    val customCategories: List<CustomCategory> = emptyList(),
    val merchantCategories: Map<String, String> = emptyMap(),
    val captureTemplates: Map<String, CaptureTemplate> = emptyMap(),
    val correctionSamples: List<BrainCorrectionSample> = emptyList(),
    val disabledSources: Set<String> = emptySet(),
)

@Serializable
data class BrainCorrectionSample(
    val snippet: String,
    val merchant: String,
    val categoryId: String,
    val title: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
)

@Serializable
data class BrainDecision(
    val capture: LedgerCapture,
    val resolvedTitle: String,
    val normalizedMerchant: String,
    val counterpartyName: String,
    val categoryId: String,
    val categoryConfidence: Double,
    val tags: List<String>,
    val note: String,
    val mood: ExpenseMood = ExpenseMood.none,
    val isSubscriptionHint: Boolean = false,
    val usedLlm: Boolean,
    val fixedRule: Boolean,
    val usedCorrectionMemory: Boolean,
    val usedTemplate: Boolean = false,
    val reasoning: String,
    val latencyMs: Long,
    val decidedAtMillis: Long = System.currentTimeMillis(),
)

@Serializable
data class BrainTelemetry(
    val totalProcessed: Int = 0,
    val llmProcessed: Int = 0,
    val ruleFallbackProcessed: Int = 0,
    val merchantNormalizedCount: Int = 0,
    val ruleFixedCount: Int = 0,
    val memoryHitCount: Int = 0,
    val avgLatencyMs: Long = 0L,
    val lastMode: String = "待机",
    val recentTraces: List<BrainTraceItem> = emptyList(),
)

@Serializable
data class BrainTraceItem(
    val id: String,
    val title: String,
    val merchant: String,
    val categoryName: String,
    val amountText: String,
    val modeLabel: String,
    val reasoning: String,
    val latencyMs: Long,
    val timestampMillis: Long,
)

/**
 * 大脑加密共享存储：保存脱敏上下文快照、待落账的大脑消化结果队列、以及大脑工作轨迹。
 */
object AiBrainStore {
    private const val PREFS_NAME = "chaoxi_ai_brain_store"
    private const val KEY_CONTEXT = "brain_context_json"
    private const val KEY_STAGED_DECISIONS = "brain_staged_decisions"
    private const val KEY_TELEMETRY = "brain_telemetry"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        coerceInputValues = true
    }

    private fun prefs(context: Context) = runCatching {
        val key = MasterKey.Builder(context.applicationContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            PREFS_NAME,
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrElse {
        context.applicationContext.getSharedPreferences("${PREFS_NAME}_fallback", Context.MODE_PRIVATE)
    }

    fun syncContextFromBook(context: Context, book: LedgerBook) {
        synchronized(this) {
            val prev = loadContext(context)
            val disabled = buildSet {
                if (!book.settings.wechatEnabled) add("wechat")
                if (!book.settings.alipayEnabled) add("alipay")
                if (!book.settings.googlePayEnabled) add("googlePay")
                if (!book.settings.taobaoEnabled) add("taobao")
                if (!book.settings.jdEnabled) add("jd")
                if (!book.settings.pinduoduoEnabled) add("pinduoduo")
                if (!book.settings.xianyuEnabled) add("xianyu")
                if (!book.settings.bankEnabled) add("bank")
                if (!book.settings.walletEnabled) add("wallet")
                if (!book.settings.otherPayEnabled) {
                    add("otherPay")
                    add("unknown")
                }
            }
            val next = BrainContextSnapshot(
                autoCaptureEnabled = book.settings.autoCaptureEnabled,
                localAiModelId = book.settings.localAiModelId,
                aiCaptureSpec = book.settings.aiCaptureSpec,
                defaultExpenseCategoryId = book.settings.defaultExpenseCategoryId,
                customRules = book.customRules,
                customCategories = book.settings.customCategories,
                merchantCategories = book.merchantCategories,
                captureTemplates = book.captureTemplates,
                correctionSamples = prev.correctionSamples,
                disabledSources = disabled,
            )
            prefs(context).edit()
                .putString(KEY_CONTEXT, json.encodeToString(BrainContextSnapshot.serializer(), next))
                .apply()
        }
    }

    fun recordUserCorrection(context: Context, entry: LedgerEntry, newCategoryId: String) {
        synchronized(this) {
            val cur = loadContext(context)
            val snippet = listOf(entry.title, entry.merchant, entry.note)
                .filter { it.isNotBlank() }
                .joinToString(" ")
                .take(80)
            if (snippet.isBlank()) return
            val sample = BrainCorrectionSample(
                snippet = snippet,
                merchant = entry.merchant.ifBlank { entry.title },
                categoryId = newCategoryId,
                title = entry.title,
            )
            val updatedSamples = (listOf(sample) + cur.correctionSamples.filterNot {
                it.merchant == sample.merchant && it.snippet == sample.snippet
            }).take(80)
            val updatedCats = cur.merchantCategories.toMutableMap().apply {
                if (sample.merchant.isNotBlank()) put(sample.merchant, newCategoryId)
            }
            val next = cur.copy(correctionSamples = updatedSamples, merchantCategories = updatedCats)
            prefs(context).edit()
                .putString(KEY_CONTEXT, json.encodeToString(BrainContextSnapshot.serializer(), next))
                .apply()
        }
    }

    /** 自动记忆 Gemma 4 高置信度识别出的单一品类商户（绝不覆盖用户已有自定义映射，也不缓存跨品类电商/支付平台）。 */
    fun learnMerchantCategories(context: Context, learned: Map<String, String>) {
        if (learned.isEmpty()) return
        synchronized(this) {
            val cur = loadContext(context)
            var changed = false
            val updated = cur.merchantCategories.toMutableMap()
            for ((merchant, catId) in learned) {
                val cleanM = merchant.trim()
                if (cleanM.length < 2 || MerchantCanonicalizer.isMultiCategoryPlatform(cleanM)) continue
                if (!updated.containsKey(cleanM)) {
                    updated[cleanM] = catId
                    changed = true
                }
            }
            if (changed) {
                val next = cur.copy(merchantCategories = updated)
                prefs(context).edit()
                    .putString(KEY_CONTEXT, json.encodeToString(BrainContextSnapshot.serializer(), next))
                    .apply()
            }
        }
    }

    fun loadContext(context: Context): BrainContextSnapshot {
        val raw = prefs(context).getString(KEY_CONTEXT, null) ?: return BrainContextSnapshot()
        return runCatching {
            json.decodeFromString(BrainContextSnapshot.serializer(), raw)
        }.getOrDefault(BrainContextSnapshot())
    }

    fun enqueueStagedDecisions(context: Context, decisions: List<BrainDecision>) {
        if (decisions.isEmpty()) return
        synchronized(this) {
            val existing = peekStagedDecisions(context).toMutableList()
            val byId = existing.associateBy { it.capture.id }.toMutableMap()
            decisions.forEach { byId[it.capture.id] = it }
            val trimmed = byId.values.sortedBy { it.decidedAtMillis }
            prefs(context).edit()
                .putString(KEY_STAGED_DECISIONS, json.encodeToString(kotlinx.serialization.builtins.ListSerializer(BrainDecision.serializer()), trimmed))
                .commit().also { check(it) { "暂存队列写入失败" } }
        }
    }

    fun peekStagedDecisions(context: Context): List<BrainDecision> {
        val raw = prefs(context).getString(KEY_STAGED_DECISIONS, null) ?: return emptyList()
        return runCatching {
            json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(BrainDecision.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    fun acknowledgeStagedDecisions(context: Context, saved: List<BrainDecision>) {
        if (saved.isEmpty()) return
        synchronized(this) {
            val committed = saved.toSet()
            val remaining = peekStagedDecisions(context).filterNot { it in committed }
            prefs(context).edit()
                .putString(KEY_STAGED_DECISIONS, json.encodeToString(kotlinx.serialization.builtins.ListSerializer(BrainDecision.serializer()), remaining))
                .commit().also { check(it) { "暂存队列写入失败" } }
        }
    }

    fun loadTelemetry(context: Context): BrainTelemetry {
        val raw = prefs(context).getString(KEY_TELEMETRY, null) ?: return BrainTelemetry()
        return runCatching {
            json.decodeFromString(BrainTelemetry.serializer(), raw)
        }.getOrDefault(BrainTelemetry())
    }

    fun appendTelemetry(context: Context, decisions: List<BrainDecision>) {
        if (decisions.isEmpty()) return
        synchronized(this) {
            val cur = loadTelemetry(context)
            val newTotal = cur.totalProcessed + decisions.size
            val llmCount = decisions.count { it.usedLlm }
            val ruleCount = decisions.size - llmCount
            val normCount = decisions.count {
                it.normalizedMerchant.isNotBlank() && it.normalizedMerchant != it.capture.merchant
            }
            val fixedCount = decisions.count { it.fixedRule }
            val memCount = decisions.count { it.usedCorrectionMemory }
            val batchAvg = decisions.map { it.latencyMs }.average().toLong()
            val blendedAvg = if (cur.totalProcessed == 0) batchAvg else ((cur.avgLatencyMs * cur.totalProcessed + batchAvg * decisions.size) / newTotal)

            val newTraces = decisions.map { d ->
                val catName = AppCategories.byId(d.categoryId).name
                BrainTraceItem(
                    id = d.capture.id,
                    title = d.resolvedTitle,
                    merchant = d.normalizedMerchant,
                    categoryName = catName,
                    amountText = "${d.capture.currency} ${"%.2f".format(d.capture.amount)}",
                    modeLabel = if (d.usedLlm) "Gemma大脑" else "规则大脑",
                    reasoning = d.reasoning,
                    latencyMs = d.latencyMs,
                    timestampMillis = d.decidedAtMillis,
                )
            }
            val updated = cur.copy(
                totalProcessed = newTotal,
                llmProcessed = cur.llmProcessed + llmCount,
                ruleFallbackProcessed = cur.ruleFallbackProcessed + ruleCount,
                merchantNormalizedCount = cur.merchantNormalizedCount + normCount,
                ruleFixedCount = cur.ruleFixedCount + fixedCount,
                memoryHitCount = cur.memoryHitCount + memCount,
                avgLatencyMs = blendedAvg,
                lastMode = if (llmCount > 0) "Gemma大脑刚整理 ${decisions.size} 笔" else "本地大脑快路径整理 ${decisions.size} 笔",
                recentTraces = (newTraces + cur.recentTraces).distinctBy { it.id }.take(20),
            )
            prefs(context).edit()
                .putString(KEY_TELEMETRY, json.encodeToString(BrainTelemetry.serializer(), updated))
                .apply()
        }
    }
}

/**
 * 本地 AI 大脑核心优化算法：
 * 1. FACT 锁定（金额/币种/时间/卡尾号绝不由模型改写）
 * 2. 商户实体归一化（去掉“科技有限公司 / 财付通-”等杂音）
 * 3. Bigram 相似历史纠错动态 Few-Shot 注入
 * 4. 时段语境压缩提示词（早/午/晚/深夜 + 商品 + 规则线索）
 * 5. 四道防线解析（严格 JSON → KV 抢救 → 单条聚焦修复 → 规则/记忆兜底）
 * 6. 后台自主消化并写入 [AiBrainStore]，无论账本锁定与否均可实时处理新通知
 */
object AiNotificationBrain {

    data class RescuedRawTransaction(
        val amount: Double,
        val currency: String,
        val entryType: EntryType,
        val isRefund: Boolean,
        val merchant: String,
        val title: String,
        val categoryId: String,
    )

    fun canonicalizeMerchant(rawMerchant: String, rawBody: String = ""): String =
        MerchantCanonicalizer.canonicalize(rawMerchant, rawBody)

    fun timePeriodCue(postedAtMillis: Long): String {
        val hour = runCatching {
            Instant.ofEpochMilli(postedAtMillis).atZone(ZoneId.systemDefault()).hour
        }.getOrDefault(12)
        return when (hour) {
            in 5..9 -> "早晨"
            in 10..13 -> "午间"
            in 14..17 -> "下午"
            in 18..21 -> "晚间"
            else -> "深夜"
        }
    }

    data class CompanionContext(
        val platform: String = "",
        val shopName: String = "",
        val itemName: String = "",
        val snippets: List<String> = emptyList(),
        val companionCount: Int = 0,
    )

    private val shoppingAndOrderSources = setOf("taobao", "jd", "pinduoduo", "xianyu", "wallet")

    /** 从同一时段（±30分钟）的多条原始通知中提炼平台、店铺与所买商品，供 Gemma 4 与规则联合分析。 */
    fun synthesizeCompanionContext(
        capture: LedgerCapture,
        companions: List<RawNotification>,
    ): CompanionContext {
        if (companions.isEmpty()) {
            val fallbackPlatform = capture.relatedSources
                .firstOrNull { CaptureLinking.isShoppingSource(it) }
                ?.let(CaptureLinking::sourceLabel)
                .orEmpty()
            return CompanionContext(
                platform = fallbackPlatform,
                itemName = capture.itemName,
            )
        }
        val relevant = companions.filter { raw ->
            val mergedRaw = "${raw.title} ${raw.body}".trim()
            if (mergedRaw.isBlank() || NotificationPromoFilter.isPromoOrAd(mergedRaw)) return@filter false
            if (mergedRaw == capture.rawBody.trim()) return@filter false
            val src = SourceRegistry.lookup(raw.packageName)?.source.orEmpty()
            src in shoppingAndOrderSources ||
                NotificationParser.extractItemName(mergedRaw).isNotBlank() ||
                mergedRaw.contains("店铺") || mergedRaw.contains("店鋪") || mergedRaw.contains("订单")
        }.take(6)

        if (relevant.isEmpty()) {
            val fallbackPlatform = capture.relatedSources
                .firstOrNull { CaptureLinking.isShoppingSource(it) }
                ?.let(CaptureLinking::sourceLabel)
                .orEmpty()
            return CompanionContext(
                platform = fallbackPlatform,
                itemName = capture.itemName,
            )
        }

        var detectedPlatform = capture.relatedSources
            .firstOrNull { CaptureLinking.isShoppingSource(it) }
            ?.let(CaptureLinking::sourceLabel)
            .orEmpty()
        var detectedItem = capture.itemName
        var detectedShop = ""

        val snippets = mutableListOf<String>()
        for (raw in relevant) {
            val full = "${raw.title} ${raw.body}".trim()
            val reg = SourceRegistry.lookup(raw.packageName)
            if (detectedPlatform.isBlank()) {
                when {
                    reg != null && CaptureLinking.isShoppingSource(reg.source) -> detectedPlatform = reg.label
                    full.contains("淘宝") || full.contains("天猫") -> detectedPlatform = "淘宝"
                    full.contains("京东") -> detectedPlatform = "京东"
                    full.contains("拼多多") -> detectedPlatform = "拼多多"
                    full.contains("闲鱼") -> detectedPlatform = "闲鱼"
                    full.contains("美团") -> detectedPlatform = "美团"
                }
            }
            if (detectedItem.isBlank()) {
                detectedItem = NotificationParser.extractItemName(full)
            }
            if (detectedShop.isBlank()) {
                val shopMatch = Regex("""(?:店铺|店鋪|店名|商家|卖家|賣家)[：:]\s*([^，,。:：;；\s]{2,24})""").find(full)
                val shop = shopMatch?.groupValues?.getOrNull(1).orEmpty().trim()
                if (shop.isNotBlank() && shop != "未识别商户") detectedShop = shop
            }
            val label = reg?.label ?: raw.sourceLabel
            snippets += "[$label] ${full.take(90)}"
        }
        return CompanionContext(
            platform = detectedPlatform,
            shopName = detectedShop,
            itemName = detectedItem,
            snippets = snippets,
            companionCount = relevant.size,
        )
    }

    fun retrieveCorrectionMemory(
        capture: LedgerCapture,
        samples: List<BrainCorrectionSample>,
        limit: Int = 2,
    ): List<BrainCorrectionSample> {
        if (samples.isEmpty()) return emptyList()
        val queryText = "${capture.title} ${capture.merchant} ${capture.itemName} ${capture.rawBody}".take(120)
        val qBigrams = bigramsOf(queryText)
        if (qBigrams.isEmpty()) return emptyList()
        return samples.mapNotNull { s ->
            val sBigrams = bigramsOf("${s.merchant} ${s.snippet}")
            if (sBigrams.isEmpty()) return@mapNotNull null
            val inter = qBigrams.intersect(sBigrams).size.toDouble()
            val union = qBigrams.union(sBigrams).size.toDouble().coerceAtLeast(1.0)
            val sim = inter / union
            if (sim >= 0.14) s to sim else null
        }.sortedByDescending { it.second }.take(limit).map { it.first }
    }

    private fun bigramsOf(text: String): Set<String> {
        val cleaned = text.lowercase().replace(Regex("""[^\p{L}\p{N}]"""), "")
        if (cleaned.length < 2) return emptySet()
        return buildSet {
            for (i in 0 until cleaned.length - 1) {
                add(cleaned.substring(i, i + 2))
            }
        }
    }

    /**
     * 核心调度入口：消化 [AutoCaptureStore] 中的待处理通知队列，全部经由本地大脑决策并暂存到 [AiBrainStore]。
     * 自动结合 [DevicePowerPolicy] 执行实时通知插队与温度/电量自适应节流。
     */
    suspend fun digestPendingQueue(
        context: Context,
        aiEngine: LocalAiEngine,
        maxItems: Int? = null,
        manualInteractive: Boolean = false,
        powerPlanOverride: DrainExecutionPlan? = null,
    ): List<BrainDecision> = withContext(Dispatchers.IO) {
        val ctx = AiBrainStore.loadContext(context)
        if (!ctx.autoCaptureEnabled) return@withContext emptyList()

        val plan = powerPlanOverride ?: DevicePowerPolicy.currentPlan(context, manualInteractive = manualInteractive)
        val allPending = AutoCaptureStore.peek(context)
        val stagedById = AiBrainStore.peekStagedDecisions(context).associateBy { it.capture.id }
        val candidates = DevicePowerPolicy.selectPrioritizedBatch(
            allPending = allPending,
            stagedById = stagedById,
            plan = plan,
            maxItemsOverride = maxItems,
        )

        val skipped = mutableListOf<LedgerCapture>()
        val active = mutableListOf<LedgerCapture>()
        for (cap in candidates) {
            val combined = listOf(cap.title, cap.merchant, cap.itemName, cap.rawBody).joinToString(" ")
            val adReason = NotificationPromoFilter.detectPromoReason(combined)
            when {
                cap.source in ctx.disabledSources -> skipped += cap
                adReason != null -> {
                    skipped += cap
                    AiBrainStore.appendTelemetry(
                        context = context,
                        decisions = listOf(
                            BrainDecision(
                                capture = cap,
                                resolvedTitle = "已拦截广告：${cap.merchant.ifBlank { cap.title }.take(18)}",
                                normalizedMerchant = cap.merchant,
                                counterpartyName = "",
                                categoryId = "daily",
                                categoryConfidence = 0.99,
                                tags = listOf("广告拦截"),
                                note = adReason,
                                usedLlm = false,
                                fixedRule = true,
                                usedCorrectionMemory = false,
                                reasoning = "本地大脑规则门卫拦截（$adReason）",
                                latencyMs = 1L,
                            )
                        ),
                    )
                }
                else -> active += cap
            }
        }
        if (skipped.isNotEmpty()) {
            AutoCaptureStore.acknowledge(context, skipped.map { it.toMap() })
        }

        val virtualBook = LedgerBook(
            customRules = ctx.customRules,
            merchantCategories = ctx.merchantCategories,
            settings = VaultSettings(
                defaultExpenseCategoryId = ctx.defaultExpenseCategoryId,
                localAiModelId = ctx.localAiModelId,
                aiCaptureSpec = ctx.aiCaptureSpec,
                customCategories = ctx.customCategories,
            ),
        )

        val decisions = mutableListOf<BrainDecision>()
        val nonTransfers = mutableListOf<LedgerCapture>()

        for (cap in active) {
            if (cap.entryType == "transfer") {
                val t0 = System.currentTimeMillis()
                val canonical = canonicalizeMerchant(cap.counterpartyName.ifBlank { cap.merchant }, cap.rawBody)
                decisions += BrainDecision(
                    capture = cap,
                    resolvedTitle = cap.title.ifBlank { "转账 · ${canonical.ifBlank { "资金划转" }}" },
                    normalizedMerchant = canonical.ifBlank { cap.counterpartyName },
                    counterpartyName = cap.counterpartyName,
                    categoryId = "transfer",
                    categoryConfidence = 0.99,
                    tags = listOf(ClassificationEngine.sourceLabel(cap.source, cap.channel), "确定性转账"),
                    note = cap.detailSummary,
                    usedLlm = false,
                    fixedRule = false,
                    usedCorrectionMemory = false,
                    reasoning = "转账走确定性隐私路径，保留交易双方并排除消费统计",
                    latencyMs = (System.currentTimeMillis() - t0).coerceAtLeast(1L),
                )
            } else {
                nonTransfers += cap
            }
        }

        // Non-transfers go through the Brain using smallest installed capture model (two-tier routing: docs/05 §3)
        val model = aiEngine.captureModelFor(virtualBook.settings)
        val llmAvailable = LlamaJniBridge.nativeLibAvailable &&
            aiEngine.isInstalled(model) &&
            !plan.preferFastPathWithoutLlm

        nonTransfers.chunked(2).forEach { batch ->
            val batchDecisions = processBatchThroughBrain(
                context = context,
                batch = batch,
                ctx = ctx,
                virtualBook = virtualBook,
                aiEngine = aiEngine,
                model = model,
                llmAvailable = llmAvailable,
            )
            decisions += batchDecisions
        }

        val rescuedIds = mutableSetOf<String>()
        // Also let local Gemma 4 Brain autonomously examine ambiguous "needs_amount" notifications (skipped under thermal/low-battery throttle)
        if (llmAvailable && plan.allowAmbiguousLlmRescue) {
            val ambiguousRaws = com.aline.jier.jier.RawNotificationStore.peek(context, 15)
                .filter { it.status == "needs_amount" && it.id !in stagedById }
                .take(4)
            for (raw in ambiguousRaws) {
                val rescued = rescueOrRejectAmbiguousRaw(raw, aiEngine, model, virtualBook.settings)
                if (rescued == null) {
                    com.aline.jier.jier.RawNotificationStore.markStatus(
                        context,
                        raw.id,
                        "unparsed",
                        "Gemma 大脑判定非真实交易或未能锁定结算金额，需要时可手动补记",
                    )
                } else {
                    rescuedIds += raw.id
                    val src = com.aline.jier.jier.SourceRegistry.lookup(raw.packageName)?.source ?: "otherPay"
                    val capChannel = ClassificationEngine.mapChannel(src).name
                    val scenario = when {
                        rescued.isRefund -> "refund"
                        rescued.entryType == EntryType.transfer -> "transferPayment"
                        rescued.entryType == EntryType.income -> "merchantReceipt"
                        else -> "merchantPayment"
                    }
                    val cap = LedgerCapture(
                        id = raw.id,
                        title = rescued.title,
                        merchant = rescued.merchant,
                        counterpartyName = if (rescued.entryType == EntryType.transfer) rescued.merchant else "",
                        itemName = "",
                        rawBody = "${raw.title} ${raw.body}".trim().take(360),
                        scenario = scenario,
                        detailSummary = buildString {
                            if (rescued.isRefund) append("退款成功 · ")
                            append("${raw.sourceLabel} · ${raw.title}")
                        }.take(120),
                        amount = rescued.amount,
                        currency = rescued.currency,
                        entryType = rescued.entryType.name,
                        channel = capChannel,
                        source = src,
                        capturedAt = Instant.ofEpochMilli(raw.postedAtMillis.takeIf { it > 0 } ?: System.currentTimeMillis()).toString(),
                        postedAtMillis = raw.postedAtMillis,
                        confidence = 0.84,
                        defaultCategoryId = rescued.categoryId,
                        profileId = raw.profileId,
                        mergeKey = "",
                        relatedSources = emptyList(),
                    )
                    decisions += BrainDecision(
                        capture = cap,
                        resolvedTitle = rescued.title,
                        normalizedMerchant = rescued.merchant,
                        counterpartyName = if (rescued.entryType == EntryType.transfer) rescued.merchant else "",
                        categoryId = rescued.categoryId,
                        categoryConfidence = 0.84,
                        tags = listOf(raw.sourceLabel, com.aline.jier.jier.model.AI_TAG),
                        note = if (rescued.isRefund) "退款 · Gemma大脑从模糊通知自动辨识冲抵" else "Gemma大脑从非标通知自动提取入账",
                        usedLlm = true,
                        fixedRule = false,
                        usedCorrectionMemory = false,
                        reasoning = "Gemma大脑全场景辨识(${rescued.entryType.name}/${rescued.currency})并锁定结算金额入账",
                        latencyMs = 95L,
                    )
                }
            }
        }

        if (decisions.isNotEmpty()) {
            val learnedMerchants = buildMap {
                for (d in decisions) {
                    if (d.usedLlm &&
                        d.capture.entryType == EntryType.expense.name &&
                        d.categoryConfidence >= 0.85 &&
                        d.normalizedMerchant.length >= 2 &&
                        !MerchantCanonicalizer.isMultiCategoryPlatform(d.normalizedMerchant)
                    ) {
                        put(d.normalizedMerchant, d.categoryId)
                    }
                }
            }
            AiBrainStore.learnMerchantCategories(context, learnedMerchants)
            AiBrainStore.enqueueStagedDecisions(context, decisions)
            rescuedIds.forEach { id ->
                com.aline.jier.jier.RawNotificationStore.markStatus(context, id, "parsed", "已核实交易，已暂存待写入")
            }
            AiBrainStore.appendTelemetry(context, decisions)
            AutoCaptureStore.acknowledge(context, decisions.map { it.capture.toMap() })
        }
        decisions
    }

    private suspend fun rescueOrRejectAmbiguousRaw(
        raw: RawNotification,
        aiEngine: LocalAiEngine,
        model: LocalAiModel,
        settings: VaultSettings? = null,
    ): RescuedRawTransaction? {
        val expCatNames = AppCategories.expenseCategories(settings).joinToString("|") { it.name }
        val incCatNames = AppCategories.incomeCategories(settings).joinToString("|") { it.name }
        val fullText = "${raw.title} ${raw.body}".trim()
        val reply = aiEngine.generateOnce(
            model = model,
            systemPrompt = "你是知账本地AI大脑。判断通知是否为已完成的真实资金变动(expense|income|refund|transfer)。促销广告、优惠券、授信额度、未支付、扣款失败、验证码、普通聊天一律填\"tx\":false。a只填本次实际结算金额(严禁填原价、优惠额、余额或4位卡尾号)。仅输出一行JSON：{\"tx\":true,\"k\":\"expense|income|refund|transfer\",\"a\":0.0,\"cur\":\"CNY\",\"m\":\"品牌或对方\",\"t\":\"简短标题\",\"c\":\"分类\"}。支出分类：$expCatNames；收入分类：$incCatNames",
            userPrompt = "${raw.sourceLabel} | ${raw.title} | ${raw.body.take(200)}",
            maxTokens = 76,
            temperature = 0.0,
            noThink = true,
            stopOnCompleteJson = true,
        ) ?: return null
        return parseRescuedRawJson(reply, raw, fullText, settings)
    }

    internal fun parseRescuedRawJson(
        reply: String,
        raw: RawNotification,
        fullText: String = "${raw.title} ${raw.body}".trim(),
        settings: VaultSettings? = null,
    ): RescuedRawTransaction? {
        val s = reply.indexOf('{')
        val e = reply.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return runCatching {
            val obj = JSONObject(reply.substring(s, e + 1))
            if (!obj.optBoolean("tx", false)) return null
            val amt = obj.optDouble("a", 0.0).takeIf { validateBrainRescuedAmount(it, fullText) } ?: return null
            val kind = obj.optString("k", "expense").trim().lowercase()
            val isRefund = kind == "refund" || fullText.contains("退款")
            val entryType = when {
                isRefund -> EntryType.income
                kind == "income" -> EntryType.income
                kind == "transfer" -> EntryType.transfer
                else -> EntryType.expense
            }
            // Ground currency against the notification text so the model never invents foreign currency codes
            val groundedCurrency = MoneyParser.currencyFromWholeText(fullText) ?: MoneyParser.DEFAULT_CURRENCY
            val merchant = canonicalizeMerchant(obj.optString("m"), fullText)
                .takeIf { it.isNotBlank() && it != "未识别商户" }
                ?: raw.sourceLabel
            val fallbackType = if (entryType == EntryType.income && !isRefund) EntryType.income else EntryType.expense
            val catId = when (entryType) {
                EntryType.transfer -> "transfer"
                else -> AppCategories.byNameOrId(obj.optString("c"), fallbackType = fallbackType, settings = settings)?.id
                    ?: if (entryType == EntryType.income && !isRefund) "salary" else "daily"
            }
            val rawTitle = cleanAiField(obj.optString("t"), maxLen = 24)
            val resolvedTitle = when {
                isRefund -> rawTitle?.let { if (it.contains("退款")) it else "$it 退款" } ?: "$merchant 退款"
                !rawTitle.isNullOrBlank() -> rawTitle
                else -> "$merchant ${AppCategories.byId(catId).name}".trim()
            }
            RescuedRawTransaction(
                amount = amt,
                currency = groundedCurrency,
                entryType = entryType,
                isRefund = isRefund,
                merchant = merchant,
                title = resolvedTitle,
                categoryId = catId,
            )
        }.getOrNull()
    }

    private suspend fun processBatchThroughBrain(
        context: Context,
        batch: List<LedgerCapture>,
        ctx: BrainContextSnapshot,
        virtualBook: LedgerBook,
        aiEngine: LocalAiEngine,
        model: LocalAiModel,
        llmAvailable: Boolean,
    ): List<BrainDecision> {
        val tStart = System.currentTimeMillis()
        val verdicts = batch.map { ClassificationEngine.ruleVerdictForCapture(it, virtualBook) }
        val preNormalized = batch.map { canonicalizeMerchant(it.merchant, it.rawBody) }
        val memoryHits = batch.map { cap -> retrieveCorrectionMemory(cap, ctx.correctionSamples) }
        val companionContexts = batch.map { cap ->
            val nearbyRaws = com.aline.jier.jier.RawNotificationStore.companionsAround(
                context = context,
                postedAtMillis = cap.postedAtMillis,
                windowMillis = 30 * 60 * 1000L,
                profileId = cap.profileId,
            )
            synthesizeCompanionContext(cap, nearbyRaws)
        }

        // 三条速度路径分流（docs/01 §3）：
        // 若单条通知无跨应用电商伴随消息，且命中：
        // 1) 用户显式自定义规则；2) 单一品类确定性品牌/工资理财规则；3) 已学会的特定商户记忆 / 历史纠错样本 / 可信模板；
        // 直接走 <3ms 免模型快路径，仅将跨品类平台（美团/淘宝/京东/拼多多等）、新商户或跨通知合单送入 Gemma 4 推理。
        val needsLlmMask = batch.indices.map { idx ->
            val cap = batch[idx]
            val normM = preNormalized[idx]
            val comp = companionContexts[idx]
            val hasShoppingContext = comp.companionCount > 0 || cap.itemName.isNotBlank()
            if (hasShoppingContext) {
                true
            } else {
                val verdict = verdicts[idx]
                val isMultiPlatform = MerchantCanonicalizer.isMultiCategoryPlatform(normM)
                val cachedCat = if (normM.isNotBlank()) {
                    MerchantCanonicalizer.lookupMerchantCategory(ctx.merchantCategories, normM, cap.rawBody)
                } else null
                val tpl = ctx.captureTemplates[ClassificationEngine.captureSkeleton(cap)]?.takeIf { it.trusted }
                val explicitCustomRuleHit = verdict.confident && verdict.matchedRuleKeyword != null
                val deterministicSingleBrandOrIncomeHit = verdict.confident && !isMultiPlatform
                val learnedSpecificMerchantHit = !isMultiPlatform &&
                    (cachedCat != null || memoryHits[idx].isNotEmpty() || tpl != null)
                !(explicitCustomRuleHit || deterministicSingleBrandOrIncomeHit || learnedSpecificMerchantHit)
            }
        }

        val aiResults: List<AiCaptureFields?>? = if (llmAvailable && needsLlmMask.any { it }) {
            val llmIndices = batch.indices.filter { needsLlmMask[it] }
            val subResults = runBatchLlmWith4TierDefense(
                batch = llmIndices.map { batch[it] },
                preNormalized = llmIndices.map { preNormalized[it] },
                verdicts = llmIndices.map { verdicts[it] },
                memoryHits = llmIndices.map { memoryHits[it] },
                companionContexts = llmIndices.map { companionContexts[it] },
                ctx = ctx,
                settings = virtualBook.settings,
                aiEngine = aiEngine,
                model = model,
            )
            if (subResults == null) {
                null
            } else {
                val full = MutableList<AiCaptureFields?>(batch.size) { null }
                llmIndices.forEachIndexed { subIdx, origIdx ->
                    full[origIdx] = subResults.getOrNull(subIdx)
                }
                full
            }
        } else null

        val elapsedPerItem = ((System.currentTimeMillis() - tStart) / batch.size.coerceAtLeast(1)).coerceAtLeast(1L)

        val acceptedDecisions = mutableListOf<BrainDecision>()
        val rejectedCaps = mutableListOf<LedgerCapture>()

        batch.forEachIndexed { idx, cap ->
            val verdict = verdicts[idx]
            val normMerchant = preNormalized[idx]
            val memHit = memoryHits[idx].firstOrNull()
            val companion = companionContexts[idx]
            val ai = aiResults?.getOrNull(idx)

            // AI 大脑语义识别出非真实交易（例如新型营销/返现/授信通知），直接拦截并不入账
            if (ai != null && !ai.isRealTransaction) {
                com.aline.jier.jier.RawNotificationStore.markStatus(
                    context, cap.id, "unparsed", "Gemma 判断为非交易，请核对原文，必要时手动补记"
                )
                rejectedCaps += cap
                return@forEachIndexed
            }

            val resolvedPlatform = ai?.platform?.takeIf { it.isNotBlank() }
                ?: companion.platform.takeIf { it.isNotBlank() }
                ?: cap.relatedSources.firstOrNull { CaptureLinking.isShoppingSource(it) }?.let(CaptureLinking::sourceLabel)
                ?: ""
            val resolvedItem = ai?.itemName?.takeIf { it.isNotBlank() }
                ?: cap.itemName.takeIf { it.isNotBlank() }
                ?: companion.itemName

            val resolvedMerchant = canonicalizeMerchant(
                ai?.merchant?.takeIf { it.isNotBlank() && it != "未识别商户" }
                    ?: companion.shopName.takeIf { it.isNotBlank() }
                    ?: normMerchant,
                cap.rawBody,
            ).ifBlank {
                resolvedPlatform.ifBlank { ClassificationEngine.sourceLabel(cap.source, cap.channel) }
            }

            val cachedCategory = MerchantCanonicalizer.lookupMerchantCategory(ctx.merchantCategories, resolvedMerchant, cap.rawBody)
                ?: MerchantCanonicalizer.lookupMerchantCategory(ctx.merchantCategories, normMerchant)
            val trustedTemplate = ctx.captureTemplates[ClassificationEngine.captureSkeleton(cap)]?.takeIf { it.trusted }
            val finalCatId: String
            val confidence: Double
            val fixedRule: Boolean
            val usedMem: Boolean
            var usedTpl = false
            val reasoning: String

            when {
                ai?.categoryId != null -> {
                    finalCatId = ai.categoryId
                    confidence = ai.categoryConfidence.takeIf { it > 0 } ?: 0.85
                    fixedRule = verdict.matchedRuleKeyword != null && ai.categoryId != verdict.categoryId
                    usedMem = memHit != null && memHit.categoryId == finalCatId
                    reasoning = buildString {
                        append("Gemma语义终审")
                        if (companion.companionCount > 0) append(" · 跨通知联想(${companion.companionCount}条伴随线索)")
                        if (resolvedPlatform.isNotBlank() || resolvedItem.isNotBlank()) {
                            append(" · ${resolvedPlatform.ifBlank { resolvedMerchant }}:${resolvedItem.ifBlank { "订单" }}")
                        } else if (normMerchant != cap.merchant && normMerchant.isNotBlank()) {
                            append(" · 商户归一($normMerchant)")
                        }
                        if (fixedRule) append(" · 纠正规则(${AppCategories.byId(verdict.categoryId).name}→${AppCategories.byId(finalCatId).name})")
                        if (usedMem) append(" · 命中历史纠错记忆")
                    }
                }
                memHit != null -> {
                    finalCatId = memHit.categoryId
                    confidence = 0.82
                    fixedRule = false
                    usedMem = true
                    reasoning = "命中历史相似纠错样本(${memHit.merchant}→${AppCategories.byId(finalCatId).name})"
                }
                !cachedCategory.isNullOrBlank() -> {
                    finalCatId = cachedCategory
                    confidence = 0.85
                    fixedRule = false
                    usedMem = false
                    reasoning = "商户记忆缓存(${resolvedMerchant}→${AppCategories.byId(finalCatId).name})"
                }
                trustedTemplate != null -> {
                    finalCatId = trustedTemplate.categoryId
                    confidence = 0.84
                    fixedRule = false
                    usedMem = false
                    usedTpl = true
                    reasoning = "可信通知模板快路径(命中${trustedTemplate.hits}次→${AppCategories.byId(finalCatId).name})"
                }
                else -> {
                    finalCatId = if (resolvedPlatform.isNotBlank() && verdict.categoryId == "daily" && resolvedItem.isBlank()) "shopping" else verdict.categoryId
                    confidence = if (verdict.confident || companion.companionCount > 0) 0.82 else 0.58
                    fixedRule = false
                    usedMem = false
                    reasoning = buildString {
                        if (companion.companionCount > 0) {
                            append("跨通知规则联想(${companion.companionCount}条·${resolvedPlatform.ifBlank { resolvedMerchant }}:${resolvedItem.ifBlank { "商品" }})")
                        } else if (verdict.matchedRuleKeyword != null) {
                            append("自定义规则命中「${verdict.matchedRuleKeyword}」")
                        } else {
                            append("规则+时段启发初判(${timePeriodCue(cap.postedAtMillis)})")
                        }
                    }
                }
            }

            val resolvedTitle = when {
                resolvedItem.isNotBlank() && (ai?.title.isNullOrBlank() || !ai!!.title!!.contains(resolvedItem)) -> {
                    val prefix = resolvedPlatform.ifBlank { resolvedMerchant }
                    if (prefix.isNotBlank()) "$prefix · $resolvedItem" else resolvedItem
                }
                !ai?.title.isNullOrBlank() -> ai!!.title!!
                else -> buildString {
                    append(resolvedMerchant)
                    append(" ")
                    append(AppCategories.byId(finalCatId).name)
                }.trim()
            }

            val synthesisNote = buildString {
                if (resolvedPlatform.isNotBlank() || resolvedItem.isNotBlank()) {
                    if (resolvedPlatform.isNotBlank()) append("平台：$resolvedPlatform")
                    if (resolvedItem.isNotBlank()) {
                        if (isNotEmpty()) append("｜")
                        append("商品：$resolvedItem")
                    }
                    if (companion.shopName.isNotBlank() && companion.shopName != resolvedPlatform) {
                        if (isNotEmpty()) append("｜")
                        append("店铺：${companion.shopName}")
                    }
                    if (isNotEmpty()) append("｜")
                    append("扣款：${ClassificationEngine.sourceLabel(cap.source, cap.channel)} ${cap.currency} ${"%.2f".format(cap.amount)}")
                }
            }
            val finalNote = when {
                !ai?.note.isNullOrBlank() && (resolvedItem.isBlank() || ai!!.note!!.contains(resolvedItem)) -> ai.note!!
                synthesisNote.isNotBlank() -> "$synthesisNote\n${cap.detailSummary}".take(420)
                else -> cap.detailSummary
            }

            val enrichedCapture = if (resolvedItem.isNotBlank() && cap.itemName.isBlank()) {
                cap.copy(itemName = resolvedItem)
            } else cap

            val tags = buildList {
                add(ClassificationEngine.sourceLabel(cap.source, cap.channel))
                if (resolvedPlatform.isNotBlank() && resolvedPlatform != ClassificationEngine.sourceLabel(cap.source, cap.channel)) {
                    add(resolvedPlatform)
                }
                if (companion.companionCount > 0) add("跨通知联想")
                if (ai != null) add(com.aline.jier.jier.model.AI_TAG)
                if (fixedRule) add(com.aline.jier.jier.model.AI_FIXED_RULE_TAG)
                addAll(verdict.tags)
                ai?.tags?.take(2)?.forEach { add(it) }
            }.distinct()

            acceptedDecisions += BrainDecision(
                capture = enrichedCapture,
                resolvedTitle = resolvedTitle,
                normalizedMerchant = resolvedMerchant,
                counterpartyName = ai?.counterpartyName ?: cap.counterpartyName,
                categoryId = finalCatId,
                categoryConfidence = confidence,
                tags = tags,
                note = finalNote,
                mood = ai?.mood ?: ExpenseMood.none,
                isSubscriptionHint = cap.rawBody.contains("自动续费") || cap.rawBody.contains("会员"),
                usedLlm = ai != null,
                fixedRule = fixedRule,
                usedCorrectionMemory = usedMem || !cachedCategory.isNullOrBlank(),
                usedTemplate = usedTpl,
                reasoning = reasoning,
                latencyMs = elapsedPerItem,
            )
        }
        if (rejectedCaps.isNotEmpty()) {
            AutoCaptureStore.acknowledge(context, rejectedCaps.map { it.toMap() })
            AiBrainStore.appendTelemetry(
                context = context,
                decisions = rejectedCaps.map { cap ->
                    BrainDecision(
                        capture = cap,
                        resolvedTitle = "已拦截广告：${cap.merchant.ifBlank { cap.title }.take(18)}",
                        normalizedMerchant = cap.merchant,
                        counterpartyName = "",
                        categoryId = "daily",
                        categoryConfidence = 0.99,
                        tags = listOf("广告拦截"),
                        note = "本地Gemma大脑识别为营销/非真实交易",
                        usedLlm = true,
                        fixedRule = false,
                        usedCorrectionMemory = false,
                        reasoning = "Gemma语义判定非真实交易（tx=false），已自动拦截不入账",
                        latencyMs = elapsedPerItem,
                    )
                },
            )
        }
        return acceptedDecisions
    }

    private suspend fun runBatchLlmWith4TierDefense(
        batch: List<LedgerCapture>,
        preNormalized: List<String>,
        verdicts: List<RuleClassificationVerdict>,
        memoryHits: List<List<BrainCorrectionSample>>,
        companionContexts: List<CompanionContext>,
        ctx: BrainContextSnapshot,
        settings: VaultSettings,
        aiEngine: LocalAiEngine,
        model: LocalAiModel,
    ): List<AiCaptureFields?>? {
        val expCatNames = AppCategories.expenseCategories(settings).joinToString("|") { it.name }
        val incCatNames = AppCategories.incomeCategories(settings).joinToString("|") { it.name }
        val fewShotBlock = memoryHits.flatten().distinctBy { it.merchant to it.categoryId }.take(3)
            .joinToString("\n") { s ->
                "纠错参考：${s.merchant}(${s.snippet.take(24)})=>${AppCategories.byId(s.categoryId, settings).name}"
            }

        val rows = batch.mapIndexed { idx, cap ->
            val timeCue = timePeriodCue(cap.postedAtMillis)
            val ruleCat = AppCategories.byId(verdicts[idx].categoryId, settings).name
            val histCat = ctx.merchantCategories[preNormalized[idx]]?.let { AppCategories.byId(it, settings).name }.orEmpty()
            val comp = companionContexts[idx]
            val item = cap.itemName.ifBlank { comp.itemName }.take(24)
            val companionStr = if (comp.snippets.isNotEmpty()) {
                "|伴随:${comp.snippets.joinToString(";").take(120)}"
            } else ""
            "$idx|$timeCue|${cap.entryType}|${cap.source}|${cap.amount}${cap.currency}|${preNormalized[idx]}|品:$item|初判:$ruleCat|史:$histCat|${cap.rawBody.take(80)}$companionStr"
        }.joinToString("\n")

        // Keep systemPrompt 100% deterministic across calls so SWA KV-cache prefix reuses the entire system prompt in 0ms!
        val sys = buildString {
            appendLine("你是知账本地AI大脑。综合扣款通知与伴随线索，判别是否真实交易(广告促销/最高领XX元/优惠券/授信/未支付一律填\"tx\":false)，提炼平台(pf)、商品(i)、归一化商户(m)、简短标题(t)并终审分类(c)。")
            appendLine("铁律：微信/支付宝是渠道，优先填真实店名；expense与refund选支出分类，非退款income选收入分类；严禁编造金额。仅输出一行严格JSON，键为\"0\",\"1\"...。")
            appendLine("支出分类：$expCatNames；收入分类：$incCatNames")
            append("每条格式：{\"tx\":true,\"t\":\"商家 用途\",\"pf\":\"\",\"m\":\"商户\",\"i\":\"\",\"c\":\"分类\"}")
        }

        val userBlock = buildString {
            if (ctx.aiCaptureSpec.isNotBlank() && ctx.aiCaptureSpec != DEFAULT_AI_CAPTURE_SPEC) {
                appendLine("偏好：${ctx.aiCaptureSpec.take(60)}")
            }
            if (fewShotBlock.isNotBlank()) appendLine(fewShotBlock)
            append(rows)
        }

        val expectedTypes = batch.map { cap ->
            if (cap.entryType == EntryType.income.name) EntryType.income else EntryType.expense
        }
        val refundHints = batch.map { cap ->
            cap.scenario == "refund" || cap.rawBody.contains("退款") || cap.rawBody.contains("退回")
        }

        val raw = aiEngine.generateOnce(
            model = model,
            systemPrompt = sys,
            userPrompt = userBlock,
            maxTokens = (84 * batch.size).coerceAtMost(180),
            temperature = 0.0,
            noThink = true,
            stopOnCompleteJson = true,
        ) ?: return null

        // Tier 1: Strict JSON
        val parsed = parseStrictBatchJson(raw, batch.size, expectedTypes, refundHints, settings).toMutableList()
        // Tier 2: Slot-isolated KV Salvage for missing slots
        for (i in parsed.indices) {
            if (parsed[i] == null) {
                parsed[i] = salvageSingleFromText(raw, i, singleObjectMode = false, expectedType = expectedTypes[i], isRefundHint = refundHints[i], settings = settings)
            }
        }
        // Tier 3: Focused Single-Item Repair for any remaining null
        for (i in parsed.indices) {
            if (parsed[i] == null) {
                val cap = batch[i]
                val allowedCats = if (expectedTypes[i] == EntryType.income && !refundHints[i]) incCatNames else expCatNames
                val repairRaw = aiEngine.generateOnce(
                    model = model,
                    systemPrompt = "只输出一行JSON：{\"m\":\"商户\",\"c\":\"分类\"}。可选分类：$allowedCats",
                    userPrompt = "${preNormalized[i]} ${cap.itemName} ${cap.rawBody.take(70)}",
                    maxTokens = 44,
                    temperature = 0.0,
                    noThink = true,
                    stopOnCompleteJson = true,
                )
                if (!repairRaw.isNullOrBlank()) {
                    parsed[i] = parseStrictSingleJson(repairRaw, expectedTypes[i], refundHints[i], settings)
                        ?: salvageSingleFromText(repairRaw, 0, singleObjectMode = true, expectedType = expectedTypes[i], isRefundHint = refundHints[i], settings = settings)
                }
            }
        }
        return parsed
    }

    fun parseStrictBatchJson(
        raw: String,
        count: Int,
        expectedTypes: List<EntryType> = emptyList(),
        refundHints: List<Boolean> = emptyList(),
        settings: VaultSettings? = null,
    ): List<AiCaptureFields?> {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return List(count) { null }
        val root = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
            ?: return List(count) { null }
        return (0 until count).map { idx ->
            val obj = root.optJSONObject(idx.toString()) ?: return@map null
            val expType = expectedTypes.getOrElse(idx) { EntryType.expense }
            val isRef = refundHints.getOrElse(idx) { false }
            jsonToAiCaptureFields(obj, expType, isRef, settings)
        }
    }

    private fun parseStrictSingleJson(
        raw: String,
        expectedType: EntryType = EntryType.expense,
        isRefundHint: Boolean = false,
        settings: VaultSettings? = null,
    ): AiCaptureFields? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return null
        return jsonToAiCaptureFields(obj, expectedType, isRefundHint, settings)
    }

    private val invalidCounterpartyTokens = listOf("商家", "店铺", "店鋪", "商户", "付款", "收款", "消费", "未识别", "未知")
    private val genericMerchantPlaceholders = setOf("未识别商户", "未识别对象", "未知商户", "未知", "null")

    private fun cleanAiField(raw: String?, maxLen: Int): String? {
        val cleaned = raw.orEmpty()
            .replace(Regex("""[\r\n"`]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleaned.isEmpty() || cleaned.lowercase() in genericMerchantPlaceholders) return null
        return cleaned.take(maxLen).trim().takeIf { it.isNotEmpty() }
    }

    internal fun parseAiMood(raw: String?): ExpenseMood {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty() || v.equals("null", ignoreCase = true)) return ExpenseMood.none
        return ExpenseMood.entries.firstOrNull {
            it.name.equals(v, ignoreCase = true) || it.label == v || v.contains(it.label)
        } ?: ExpenseMood.none
    }

    internal fun jsonToAiCaptureFields(
        obj: JSONObject,
        expectedType: EntryType = EntryType.expense,
        isRefundHint: Boolean = false,
        settings: VaultSettings? = null,
    ): AiCaptureFields? {
        val isTx = obj.optBoolean("tx", true)
        if (!isTx) {
            return AiCaptureFields(isRealTransaction = false, categoryConfidence = 0.99)
        }
        val catName = obj.optString("c").trim()
        val desiredCatType = if (expectedType == EntryType.income && !isRefundHint) EntryType.income else EntryType.expense
        val rawCat = AppCategories.byNameOrId(catName, fallbackType = desiredCatType, settings = settings) ?: return null
        // Guard against an income entry (e.g. 工资/收款) being assigned an expense category
        val cat = if (desiredCatType == EntryType.income && rawCat.type != EntryType.income) {
            return null
        } else rawCat
        val tagsArr = obj.optJSONArray("g") ?: JSONArray()
        val tags = buildList {
            for (i in 0 until min(tagsArr.length(), 3)) {
                val t = cleanAiField(tagsArr.optString(i), maxLen = 6)
                if (t != null) add(t)
            }
        }
        val title = cleanAiField(obj.optString("t"), maxLen = 24)
        val merchant = cleanAiField(obj.optString("m"), maxLen = 20)
        val rawCounterparty = cleanAiField(obj.optString("p"), maxLen = 16)
        // 反编造（docs/02 §4 & docs/06 §5）：若模型把商家名/标题抄成付款方或含“商家/店铺/付款”，强制丢弃
        val safeCounterparty = rawCounterparty?.takeUnless { p ->
            (title != null && p.equals(title, ignoreCase = true)) ||
                (merchant != null && (p.equals(merchant, ignoreCase = true) ||
                    canonicalizeMerchant(p).equals(canonicalizeMerchant(merchant), ignoreCase = true) && canonicalizeMerchant(p).isNotBlank())) ||
                invalidCounterpartyTokens.any { p.contains(it) }
        }
        val itemName = cleanAiField(obj.optString("i"), maxLen = 24)
        val platform = cleanAiField(obj.optString("pf"), maxLen = 12)
        val note = cleanAiField(obj.optString("n"), maxLen = 40)
        val mood = parseAiMood(obj.optString("d"))
        val rawCc = obj.opt("cc")
        val parsedCc = when (rawCc) {
            is Number -> rawCc.toDouble()
            is String -> rawCc.trim().toDoubleOrNull() ?: 0.85
            else -> 0.85
        }.coerceIn(0.0, 1.0)

        return AiCaptureFields(
            title = title,
            merchant = merchant,
            counterpartyName = safeCounterparty,
            itemName = itemName,
            platform = platform,
            categoryId = cat.id,
            categoryConfidence = parsedCc,
            tags = tags,
            note = note,
            mood = mood,
            isRealTransaction = true,
        )
    }

    /**
     * Tier 2 槽位隔离文本抢救（修复原实现忽略 index 导致第 0 条商户/分类串入第 1 条的缺陷）：
     * 仅在命中当前序号 `"$index"` 所属的 180 字局部窗口（或单条修复模式）内提取分类与商户，置信度固定为 0.50。
     */
    fun salvageSingleFromText(
        raw: String,
        index: Int,
        singleObjectMode: Boolean = false,
        expectedType: EntryType = EntryType.expense,
        isRefundHint: Boolean = false,
        settings: VaultSettings? = null,
    ): AiCaptureFields? {
        val window = if (singleObjectMode) {
            raw.take(200)
        } else {
            val anchor = Regex(""""$index"\s*:\s*\{""").find(raw)
                ?: if (index == 0 && !raw.contains("\"1\"")) Regex("""\{""").find(raw) else null
            if (anchor == null) return null
            val nextAnchor = Regex(""""${index + 1}"\s*:\s*\{""").find(raw, anchor.range.last + 1)
            val endExclusive = min(raw.length, min(anchor.range.first + 180, nextAnchor?.range?.first ?: raw.length))
            raw.substring(anchor.range.first, endExclusive)
        }

        val desiredCatType = if (expectedType == EntryType.income && !isRefundHint) EntryType.income else EntryType.expense
        // Require explicit `"c":` field prefix (even if closing quote/brace was truncated) so a category word inside `"m"`/`"t"` is never misread as `"c"`
        val rawCat = Regex(""""c"\s*:\s*"?([^",}\r\n]{1,16})""").find(window)?.groupValues?.getOrNull(1)?.trim()
        val catHit = (if (!rawCat.isNullOrBlank()) {
            AppCategories.byNameOrId(rawCat, fallbackType = desiredCatType, settings = settings)
                ?.takeIf { desiredCatType != EntryType.income || it.type == EntryType.income }
        } else if (singleObjectMode && !window.contains("\"m\"") && !window.contains("\"t\"")) {
            AppCategories.allWith(settings)
                .filter { desiredCatType != EntryType.income || it.type == EntryType.income }
                .sortedByDescending { it.name.length }
                .firstOrNull { window.contains(it.name) }
        } else {
            null
        }) ?: return null
        val mMatch = Regex(""""m"\s*:\s*"([^"]{1,24})"""").find(window)?.groupValues?.getOrNull(1)
        val tMatch = Regex(""""t"\s*:\s*"([^"]{1,30})"""").find(window)?.groupValues?.getOrNull(1)
        return AiCaptureFields(
            title = cleanAiField(tMatch, maxLen = 24),
            merchant = cleanAiField(mMatch, maxLen = 20),
            categoryId = catHit.id,
            categoryConfidence = 0.50,
        )
    }

    /** 将暂存的大脑决策提交为正式账本流水（保持 FACT 字段绝对不可变） */
    fun commitDecisionToBook(book: LedgerBook, decision: BrainDecision): LedgerBook {
        val aiFields = if (decision.usedLlm) {
            AiCaptureFields(
                title = decision.resolvedTitle,
                merchant = decision.normalizedMerchant,
                counterpartyName = decision.counterpartyName,
                categoryId = decision.categoryId,
                categoryConfidence = decision.categoryConfidence,
                tags = decision.tags,
                note = decision.note,
                mood = decision.mood,
            )
        } else {
            AiCaptureFields(
                title = decision.resolvedTitle,
                merchant = decision.normalizedMerchant,
                counterpartyName = decision.counterpartyName,
                categoryId = null,
                categoryConfidence = decision.categoryConfidence,
                tags = decision.tags,
                note = decision.note,
                mood = decision.mood,
            )
        }
        val ruleVerdict = ClassificationEngine.ruleVerdictForCapture(decision.capture, book)
            .copy(categoryId = decision.categoryId)
        return ClassificationEngine.applyCaptureToBook(
            book = book,
            capture = decision.capture,
            aiFields = aiFields,
            ruleVerdict = ruleVerdict,
            usedTemplate = decision.usedTemplate,
            usedCache = decision.usedCorrectionMemory,
        )
    }

    /** 为「通知原文收件箱」里未识别金额的模糊通知提供 AI 大脑二次抢救（支持支出/收入/退款/转账与多币种） */
    suspend fun rescueRawNotification(
        raw: RawNotification,
        aiEngine: LocalAiEngine,
        settings: VaultSettings,
    ): RescuedRawTransaction? = withContext(Dispatchers.IO) {
        val model = aiEngine.captureModelFor(settings)
        if (!LlamaJniBridge.nativeLibAvailable || !aiEngine.isInstalled(model)) return@withContext null
        rescueOrRejectAmbiguousRaw(raw, aiEngine, model, settings)
    }
}
