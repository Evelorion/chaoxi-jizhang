package com.aline.jier.jier.ai

import com.aline.jier.jier.LedgerCapture
import com.aline.jier.jier.engine.AiCaptureFields
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.engine.MerchantCanonicalizer
import com.aline.jier.jier.engine.NlpParser
import com.aline.jier.jier.engine.RuleClassificationVerdict
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.ChatLink
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerAiMessage
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.PaymentChannel
import com.aline.jier.jier.model.VaultSettings
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

enum class QueryIntent {
    sum, count, average, compare, top_merchant, top_category, latest, monthly_summary, find, fuzzy, budget_status, anomalies
}

data class LedgerQuerySpec(
    val continueContext: Boolean = false,
    val intent: QueryIntent = QueryIntent.sum,
    val merchant: String? = null,
    val categoryId: String? = null,
    val channel: PaymentChannel? = null,
    val amountTarget: Double? = null,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val limit: Int? = null,
    val askTimeOnly: Boolean = false,
) {
    fun mergedWith(previous: LedgerQuerySpec?): LedgerQuerySpec {
        if (!continueContext || previous == null) return this
        val switchingToMerchant = merchant != null && categoryId == null
        val switchingToCategory = categoryId != null && merchant == null
        return LedgerQuerySpec(
            continueContext = true,
            intent = intent,
            merchant = if (switchingToCategory) null else (merchant ?: previous.merchant),
            categoryId = if (switchingToMerchant) null else (categoryId ?: previous.categoryId),
            channel = channel ?: previous.channel,
            amountTarget = amountTarget ?: previous.amountTarget,
            startDate = startDate ?: previous.startDate,
            endDate = endDate ?: previous.endDate,
            limit = limit ?: previous.limit,
            askTimeOnly = askTimeOnly,
        )
    }
}

data class TransactionDraft(
    val id: String = UUID.randomUUID().toString(),
    val selected: Boolean = true,
    val title: String,
    val merchant: String,
    val amount: Double,
    val currency: String = "CNY",
    val categoryId: String = "daily",
    val type: EntryType = EntryType.expense,
    val channel: PaymentChannel = PaymentChannel.other,
    val occurredDate: LocalDate = LocalDate.now(),
    val note: String = "",
)

sealed interface PendingChatAction {
    data class Add(val drafts: List<TransactionDraft>) : PendingChatAction
    data class UpdateCategory(
        val entry: LedgerEntry,
        val newCategoryId: String,
        val newMerchant: String? = null,
    ) : PendingChatAction

    data class Delete(val entry: LedgerEntry) : PendingChatAction
}

data class ChatAnswerResult(
    val replyText: String,
    val links: List<ChatLink> = emptyList(),
    val pendingAction: PendingChatAction? = null,
    val usedRuleFastPath: Boolean = false,
    val resolvedSpec: LedgerQuerySpec? = null,
    val brainNote: String = "",
)

data class AiBrainQueryPlan(
    val mode: String = "query", // query | add | analyze | chat
    val correctedQuestion: String = "",
    val spec: LedgerQuerySpec? = null,
    val keyword: String? = null,
    val relatedTerms: List<String> = emptyList(),
    val reasoning: String = "",
    val addAmount: Double? = null,
    val addTitle: String? = null,
    val addMerchant: String? = null,
    val addCategoryId: String? = null,
    val addIsIncome: Boolean = false,
)

data class SmartPromptSuggestion(
    val label: String,
    val prompt: String,
)

class LedgerQueryEngine(private val aiEngine: LocalAiEngine) {

    private var lastQuerySpec: LedgerQuerySpec? = null

    fun resetContext() {
        lastQuerySpec = null
    }

    fun buildSuggestions(book: LedgerBook): List<SmartPromptSuggestion> {
        val list = mutableListOf(
            SmartPromptSuggestion("本月花了多少", "这个月一共花了多少？"),
            SmartPromptSuggestion("上月对比", "本月和上个月消费对比如何？"),
            SmartPromptSuggestion("哪类花最多", "这个月哪个分类花得最多？"),
        )
        if (book.budgets.isNotEmpty()) {
            list += SmartPromptSuggestion("预算还剩多少", "我的预算还剩多少，每天能花多少？")
        }
        val anomalies = LedgerStatsEngine.detectAnomalies(book)
        if (anomalies.isNotEmpty()) {
            list += SmartPromptSuggestion("近期异常提醒", "最近有什么异常消费吗？")
        }
        val topMerchant = book.entries.filter { it.type == EntryType.expense && it.merchant.isNotBlank() }
            .groupingBy { it.merchant }.eachCount().maxByOrNull { it.value }?.key
        if (!topMerchant.isNullOrBlank()) {
            list += SmartPromptSuggestion("$topMerchant 花费", "我在$topMerchant 一共花了多少？")
        }
        list += SmartPromptSuggestion("记一笔示例", "帮我记一笔今天午饭花了35元")
        return list.take(6)
    }

    suspend fun answerQuestion(
        question: String,
        book: LedgerBook,
        history: List<LedgerAiMessage> = emptyList(),
        onStreamChunk: ((String) -> Unit)? = null,
    ): ChatAnswerResult {
        val trimmed = question.trim()
        if (trimmed.isEmpty()) {
            return ChatAnswerResult("你可以问我消费统计、省钱建议，或直接说“午饭花了35元”让我帮你记账。")
        }

        // 0. Check if user explicitly asks to edit/delete/add via structured command
        detectWriteAction(trimmed, book)?.let { action ->
            val msg = when (action) {
                is PendingChatAction.Add -> {
                    if (action.drafts.size == 1) {
                        val d = action.drafts.first()
                        "已为你识别到 1 笔${d.type.label}草稿，确认后即可写入账本："
                    } else {
                        "已为你识别到 ${action.drafts.size} 笔草稿，请勾选并确认写入："
                    }
                }
                is PendingChatAction.UpdateCategory ->
                    "找到「${action.entry.title.ifBlank { action.entry.merchant }}」，确认将其分类调整为「${AppCategories.byId(action.newCategoryId).name}」吗？"
                is PendingChatAction.Delete ->
                    "确认要删除「${action.entry.title.ifBlank { action.entry.merchant }} (${Currencies.of(action.entry.currency).format(action.entry.amount)})」吗？"
            }
            return ChatAnswerResult(
                replyText = msg,
                pendingAction = action,
                usedRuleFastPath = true,
                brainNote = "识别到账本变更操作",
            )
        }

        val deepAi = needsDeepAiReasoning(trimmed)

        // 1. 确定性高频问题（如问候、收支统计、预算余额等）先走毫秒级本地精确计算，
        // 避免让 4B 大模型重跑数百 token；深度分析/建议/错别字/语义联想仍交由Gemma AI 大脑处理。
        if (!deepAi) {
            handleSpecialTopicQuestion(trimmed, book)?.let { return it }

            val ruleSpec = parseQueryByRules(trimmed, book.settings)
            if (ruleSpec != null) {
                val effective = ruleSpec.mergedWith(lastQuerySpec)
                val result = executeQuerySpec(effective, book, allowModelPolish = false)
                if (result.links.isNotEmpty() || effective.intent in setOf(QueryIntent.sum, QueryIntent.count, QueryIntent.compare, QueryIntent.budget_status, QueryIntent.anomalies, QueryIntent.monthly_summary)) {
                    lastQuerySpec = effective
                    return result.copy(usedRuleFastPath = true, resolvedSpec = effective)
                }
            }
        }

        // 2. 当本地Gemma模型已就绪时，AI 大脑主控全局：语义理解（含错别字如“粘贴→昨天”）、常识联想与分析建议
        if (aiEngine.isReady(book.settings)) {
            orchestrateWithAiBrain(trimmed, book, history, onStreamChunk)?.let { return it }
        }

        // 3. 离线/未装模型兜底：主题直答 + 规则快路径 + 模糊匹配 + 数据摘要
        handleSpecialTopicQuestion(trimmed, book)?.let { return it }

        val ruleSpec = parseQueryByRules(trimmed, book.settings)
        if (ruleSpec != null) {
            val effective = ruleSpec.mergedWith(lastQuerySpec)
            val result = executeQuerySpec(effective, book, allowModelPolish = false)
            if (result.links.isNotEmpty() || effective.intent in setOf(QueryIntent.sum, QueryIntent.count, QueryIntent.compare, QueryIntent.budget_status, QueryIntent.anomalies, QueryIntent.monthly_summary)) {
                lastQuerySpec = effective
            }
            return result.copy(usedRuleFastPath = true, resolvedSpec = effective)
        }

        // 3. Tier 3: Bigram FTS + TF-IDF Cosine Fuzzy Search
        val fuzzyHits = searchFuzzy(trimmed, book, limit = 5)
        if (fuzzyHits.isNotEmpty()) {
            val clusters = SemanticConceptIndex.matchClusters(trimmed)
            if (clusters.isNotEmpty()) {
                buildSemanticConceptReply(trimmed, book, clusters, fuzzyHits)?.let {
                    return it.copy(usedRuleFastPath = true)
                }
            }
            val lines = fuzzyHits.joinToString("\n") { e ->
                val dt = e.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                "• $dt ${entryDisplayName(e)} ${Currencies.of(e.currency).format(e.amount)}（${AppCategories.byId(e.categoryId).name}）"
            }
            val totalCny = fuzzyHits.filter { it.type == EntryType.expense }
                .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
            val header = if (totalCny > 0.0) {
                "找到 ${fuzzyHits.size} 笔相关流水（合计支出 ${Currencies.cny.format(totalCny)}）："
            } else {
                "为你找到 ${fuzzyHits.size} 笔最相关的流水："
            }
            return ChatAnswerResult(
                replyText = "$header\n$lines",
                links = listOf(ChatLink("查看匹配的 ${fuzzyHits.size} 笔流水", fuzzyHits.map { it.id })),
                usedRuleFastPath = true,
            )
        }

        // 4. Tier 4: Dynamic, data-backed conversational reply (never a single canned sentence!)
        return buildDynamicOfflineReply(trimmed, book)
    }

    private fun needsDeepAiReasoning(question: String): Boolean {
        val lower = question.lowercase()
        val keywords = listOf(
            "分析", "建议", "推荐", "为什么", "怎么", "如何", "原因",
            "省钱", "优化", "合理", "评估", "预测", "习惯", "评价",
            "总结一下", "深度", "对比", "趋势",
        )
        return keywords.any { lower.contains(it) }
    }

    /**
     * AI 大脑总控流程（Stage A 语义与纠偏规划 → Kotlin 精确查库核算 → Stage B 流式生成回答）。
     * 既发挥Gemma对自然语言/错别字/隐含意图的理解，又确保账本数字 100% 真实零幻觉。
     */
    private suspend fun orchestrateWithAiBrain(
        question: String,
        book: LedgerBook,
        history: List<LedgerAiMessage>,
        onStreamChunk: ((String) -> Unit)?,
    ): ChatAnswerResult? {
        val model = aiEngine.activeChatModel(book.settings)
        val today = LocalDate.now()
        val preRuleSpec = parseQueryByRules(question, book.settings)
        val preConcepts = SemanticConceptIndex.matchClusters(question)
        val preFuzzy = if (preRuleSpec == null && preConcepts.isEmpty()) {
            searchFuzzy(question, book, limit = 6)
        } else {
            emptyList()
        }
        val preTopicHint = handleSpecialTopicQuestion(question, book)

        // Avoid a redundant blocking Stage-A JSON pass when deterministic parsers / concept index /
        // fuzzy retrieval already understood the intent cleanly — cuts LLM latency nearly in half!
        val needsStageAPlanner = preRuleSpec == null &&
            preConcepts.isEmpty() &&
            preFuzzy.isEmpty() &&
            preTopicHint == null

        val plan: AiBrainQueryPlan? = if (needsStageAPlanner) {
            val recentCtx = history.takeLast(2).joinToString("|") { "${it.role}:${it.text.take(36)}" }
            val merchantCatalog = buildMerchantDirectorySummary(book, limit = 12)
            val planSys = buildString {
                appendLine("你是本地记账AI规划器。仅用户明确要求新增时使用 add，金额必须来自本次输入。查找、统计、假设和预算问题禁止生成记账草稿。例：昨天花了多少→query；记一笔午饭18元→add；每月能省多少→analyze。修正常见错别字并关联可能商户/分类，仅输出一行严格JSON：")
                appendLine("""{"mode":"query|add|analyze|chat","corrected":"理解后问句","intent":"find|sum|count|average|compare|top_merchant|top_category|latest|monthly_summary|budget_status|anomalies","days_ago":null,"start":null,"end":null,"merchant":null,"category":null,"channel":null,"keyword":null,"related_terms":[],"reasoning":"简短思路","amount":null,"title":null,"type":"expense"}""")
                append("今天=$today；days_ago:0今天,1昨天,7近7天,30本月,-1上月。")
                if (merchantCatalog.isNotBlank()) append("常见商户:$merchantCatalog")
            }
            val planPrompt = if (recentCtx.isNotBlank()) "上文($recentCtx)\n输入:$question" else question
            val rawPlan = aiEngine.generateOnce(
                model = model,
                systemPrompt = planSys,
                userPrompt = planPrompt,
                maxTokens = 96,
                temperature = 0.0,
                noThink = true,
                stopOnCompleteJson = true,
            )
            rawPlan?.let { parseBrainPlanJson(it, today) }
        } else {
            null
        }

        // Handle AI-extracted quick add draft
        if (plan?.mode == "add" && plan.addAmount != null && supportedAmount(plan.addAmount, question)) {
            val catId = plan.addCategoryId ?: if (plan.addIsIncome) "salary" else "daily"
            val title = plan.addTitle?.ifBlank { plan.addMerchant } ?: AppCategories.byId(catId).name
            val draft = TransactionDraft(
                title = title,
                merchant = plan.addMerchant?.ifBlank { title } ?: title,
                amount = plan.addAmount,
                categoryId = catId,
                type = if (plan.addIsIncome) EntryType.income else EntryType.expense,
                occurredDate = plan.spec?.startDate ?: today,
                note = "Gemma大脑语义识别",
            )
            return ChatAnswerResult(
                replyText = "Gemma大脑已为你识别到 1 笔${draft.type.label}草稿，确认后即可入账：",
                pendingAction = PendingChatAction.Add(listOf(draft)),
                usedRuleFastPath = false,
                brainNote = "Gemma理解：语义记账拆解",
            )
        }

        val effectiveQueryText = plan?.correctedQuestion?.takeIf { it.isNotBlank() } ?: question
        val ruleFallbackSpec = parseQueryByRules(effectiveQueryText, book.settings) ?: parseQueryByRules(question, book.settings)
        val rawSpec = when {
            plan?.spec != null && ruleFallbackSpec != null -> LedgerQuerySpec(
                continueContext = plan.spec.continueContext,
                intent = plan.spec.intent,
                merchant = plan.spec.merchant ?: ruleFallbackSpec.merchant,
                categoryId = plan.spec.categoryId ?: ruleFallbackSpec.categoryId,
                channel = plan.spec.channel ?: ruleFallbackSpec.channel,
                startDate = plan.spec.startDate ?: ruleFallbackSpec.startDate,
                endDate = plan.spec.endDate ?: ruleFallbackSpec.endDate,
            ).mergedWith(lastQuerySpec)
            plan?.spec != null -> plan.spec.mergedWith(lastQuerySpec)
            ruleFallbackSpec != null -> ruleFallbackSpec.mergedWith(lastQuerySpec)
            else -> null
        }

        // If `merchant` is actually a conceptual term (e.g. "汉堡") that doesn't appear literally in ledger entries,
        // don't let it filter out semantic matches like "麦当劳"! Move it into semantic retrieval terms instead.
        val literalMerchantMatch = rawSpec?.merchant?.let { m ->
            book.entries.any { entryContainsTerm(it, m) }
        } == true
        val mergedSpec = if (rawSpec != null && !literalMerchantMatch && rawSpec.merchant != null) {
            rawSpec.copy(merchant = null)
        } else {
            rawSpec
        }

        val semanticClusters = (
            SemanticConceptIndex.matchClusters(question) +
                SemanticConceptIndex.matchClusters(effectiveQueryText) +
                plan?.relatedTerms.orEmpty().flatMap { SemanticConceptIndex.matchClusters(it) }
            ).distinctBy { it.name }
        val extraSearchTerms = buildList<String> {
            plan?.spec?.merchant?.let(::add)
            plan?.addMerchant?.let(::add)
            plan?.keyword?.let(::add)
            addAll(plan?.relatedTerms.orEmpty())
            semanticClusters.forEach { addAll(it.allTerms) }
        }.distinct()

        // Retrieve ground-truth ledger slice (combining structured query + AI/concept semantic retrieval)
        var exactResult: ChatAnswerResult? = null
        val matchedEntries = mutableListOf<LedgerEntry>()
        val dateRangeScoped = if (mergedSpec != null) {
            val strictMatches = filterEntries(mergedSpec, book.entries)
            val hasSemanticTerms = extraSearchTerms.isNotEmpty() || semanticClusters.isNotEmpty()
            if (!hasSemanticTerms && (rawSpec?.merchant == null || literalMerchantMatch)) {
                exactResult = executeQuerySpec(mergedSpec, book, allowModelPolish = false)
            }
            if (exactResult?.links?.isNotEmpty() == true ||
                mergedSpec.intent in setOf(QueryIntent.budget_status, QueryIntent.anomalies, QueryIntent.monthly_summary, QueryIntent.compare)
            ) {
                lastQuerySpec = mergedSpec
            }
            strictMatches
        } else emptyList()

        // Smart semantic search across related terms & concept clusters (within date window first, then full history if empty)
        val combinedQuery = listOfNotNull(effectiveQueryText, plan?.keyword, plan?.relatedTerms?.joinToString(" ")).joinToString(" ")
        val scopedBook = if (mergedSpec?.startDate != null || mergedSpec?.endDate != null) {
            val inWindow = book.entries.filter { e ->
                val d = e.occurredLocalDateTime().toLocalDate()
                (mergedSpec.startDate == null || !d.isBefore(mergedSpec.startDate)) &&
                    (mergedSpec.endDate == null || !d.isAfter(mergedSpec.endDate))
            }
            book.copy(entries = inWindow)
        } else book

        val semanticHitsInWindow = searchFuzzy(combinedQuery, scopedBook, limit = 10, extraTerms = extraSearchTerms)
        val semanticHitsAll = if (semanticHitsInWindow.isEmpty() && scopedBook !== book) {
            searchFuzzy(combinedQuery, book, limit = 10, extraTerms = extraSearchTerms)
        } else semanticHitsInWindow

        if (semanticHitsAll.isNotEmpty()) {
            matchedEntries += semanticHitsAll
        } else if (dateRangeScoped.isNotEmpty() && !question.contains("最近")) {
            matchedEntries += dateRangeScoped.take(10)
        } else {
            dateRangeScoped.forEach { hit -> if (matchedEntries.none { it.id == hit.id }) matchedEntries += hit }
        }

        // Note if matches came from earlier than explicit "最近" window
        val matchedOutsideRecentWindow = semanticHitsInWindow.isEmpty() && semanticHitsAll.isNotEmpty()

        val typoCorrected = plan?.correctedQuestion?.takeIf {
            it.isNotBlank() && it != question && !question.contains(it)
        }

        // Fast short-circuit after Stage-A typo/intent planning:
        // If this is a structured factual lookup (not deep saving/habit analysis) and Kotlin already computed
        // the exact answer, return immediately without burning another 500+ tokens in an open-ended Stage-B pass!
        if (!needsDeepAiReasoning(question) && exactResult != null && semanticClusters.isEmpty()) {
            val perf = LlamaJniBridge.lastPerfSummary()
            val note = buildString {
                if (typoCorrected != null) append("Gemma纠偏「$question → $typoCorrected」")
                else append("Gemma语义规划(${plan?.mode ?: "query"})")
                if (perf.isNotBlank()) append(" · $perf")
            }
            return exactResult.copy(
                usedRuleFastPath = false,
                resolvedSpec = mergedSpec,
                brainNote = note,
            )
        }

        val topicHint = handleSpecialTopicQuestion(effectiveQueryText, book)
            ?: handleSpecialTopicQuestion(question, book)

        val semanticFallbackAnswer = buildSemanticConceptReply(
            question = question,
            book = book,
            clusters = semanticClusters,
            hits = matchedEntries,
            outsideRecentWindow = matchedOutsideRecentWindow,
        )

        val deepAnalysisMode = needsDeepAiReasoning(question) && isAdviceOrAnalysisQuestion(question)

        // Token budget discipline (docs/03 §7.4 & §8): hand at most Top 5 matched candidates to the model
        val groundingFacts = buildString {
            if (typoCorrected != null) appendLine("纠偏理解：$typoCorrected")
            if (semanticClusters.isNotEmpty()) {
                val cNames = semanticClusters.joinToString("、") { it.name }
                appendLine("关联场景：$cNames")
            }
            if (matchedOutsideRecentWindow) appendLine("提示：近期窗口内无记录，以下为更早历史匹配")
            if (semanticHitsAll.isEmpty()) {
                exactResult?.let { appendLine("精确统计：${it.replyText}") }
            }
            if (deepAnalysisMode) {
                topicHint?.let { appendLine("专项参考：${it.replyText}") }
            }
            if (matchedEntries.isNotEmpty()) {
                val topMatches = matchedEntries.take(5)
                val totalMatchedCny = matchedEntries
                    .filter { it.type == EntryType.expense }
                    .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                appendLine("命中流水（共${matchedEntries.size}笔，支出合计${Currencies.cny.format(totalMatchedCny)}，列前${topMatches.size}笔）：")
                topMatches.forEach { e ->
                    val dt = e.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
                    appendLine("- $dt ${entryDisplayName(e)} ${Currencies.of(e.currency).format(e.amount)} (${AppCategories.byId(e.categoryId).name})")
                }
            } else {
                appendLine("命中流水：0笔")
            }
        }

        val digestForValidation = buildLedgerDigest(
            book = book,
            matchedEntries = matchedEntries,
            includeMatchedSection = false,
            compactMode = !deepAnalysisMode && matchedEntries.isNotEmpty(),
        )

        val llmReply = generateOpenEndedLlmReply(
            question = question,
            book = book,
            history = history,
            onStreamChunk = onStreamChunk,
            matchedEntries = matchedEntries,
            extraGroundingFacts = groundingFacts,
            compactDigest = !deepAnalysisMode && matchedEntries.isNotEmpty(),
            // Kotlin already pre-computes 100% of ground-truth numbers in digest + groundingFacts;
            // keep noThink=true on mobile so Gemma streams visible text immediately without burning 150+ hidden thought tokens.
            enableThinking = false,
        )?.takeIf { reply ->
            isGroundedNumericReply("$digestForValidation\n$groundingFacts", reply)
        }

        val finalReply = llmReply?.takeIf { it.isNotBlank() }
            ?: semanticFallbackAnswer?.replyText
            ?: exactResult?.replyText
            ?: topicHint?.replyText
            ?: return null

        val links = buildList {
            if (matchedEntries.isNotEmpty()) {
                add(ChatLink("查看匹配的 ${matchedEntries.size} 笔流水", matchedEntries.map { it.id }))
            }
            exactResult?.links?.let { if (isEmpty()) addAll(it) }
            if (isEmpty() && topicHint != null) {
                addAll(topicHint.links)
            }
        }.distinctBy { it.label }

        val perfSummary = LlamaJniBridge.lastPerfSummary()
        val brainNote = buildString {
            when {
                typoCorrected != null -> append("纠偏「$question → $typoCorrected」")
                semanticClusters.isNotEmpty() -> append("Gemma常识联想「${semanticClusters.first().name}」")
                !plan?.reasoning.isNullOrBlank() -> append("Gemma推理：${plan!!.reasoning.take(16)}")
                plan != null -> append("Gemma语义规划(${plan.mode})")
                else -> append("Gemma大脑检索")
            }
            if (matchedEntries.isNotEmpty()) append(" · 关联 ${matchedEntries.size} 笔流水")
            if (perfSummary.isNotBlank()) append(" · $perfSummary")
        }

        return ChatAnswerResult(
            replyText = finalReply,
            links = links,
            usedRuleFastPath = false,
            resolvedSpec = mergedSpec,
            brainNote = brainNote,
        )
    }

    companion object {
        fun parseBrainPlanJson(raw: String, today: LocalDate = LocalDate.now()): AiBrainQueryPlan? {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            return runCatching {
                val obj = JSONObject(raw.substring(start, end + 1))
                val mode = obj.optString("mode", "query").ifBlank { "query" }
                val corrected = obj.optString("corrected").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
                val intentStr = obj.optString("intent", "find")
                val intent = QueryIntent.entries.firstOrNull { it.name == intentStr } ?: QueryIntent.find
                val daysAgo = if (obj.has("days_ago") && !obj.isNull("days_ago")) obj.optInt("days_ago", Int.MIN_VALUE) else Int.MIN_VALUE

                var startDate = obj.optString("start").takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                var endDate = obj.optString("end").takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                if (startDate == null && daysAgo != Int.MIN_VALUE) {
                    when {
                        daysAgo == 0 -> { startDate = today; endDate = today }
                        daysAgo == 1 -> { val d = today.minusDays(1); startDate = d; endDate = d }
                        daysAgo == 2 -> { val d = today.minusDays(2); startDate = d; endDate = d }
                        daysAgo in 3..29 -> { startDate = today.minusDays(daysAgo.toLong() - 1); endDate = today }
                        daysAgo == 30 -> { startDate = YearMonth.from(today).atDay(1); endDate = today }
                        daysAgo < 0 -> { val ym = YearMonth.from(today).minusMonths(1); startDate = ym.atDay(1); endDate = ym.atEndOfMonth() }
                    }
                }

                val catRaw = obj.optString("category").takeIf { it.isNotBlank() && it != "null" }
                val catId = AppCategories.byNameOrId(catRaw)?.id
                val chRaw = obj.optString("channel").takeIf { it.isNotBlank() && it != "null" }
                val channel = when {
                    chRaw == null -> null
                    chRaw.contains("微信") -> PaymentChannel.wechatPay
                    chRaw.contains("支付宝") -> PaymentChannel.alipay
                    chRaw.contains("银行") -> PaymentChannel.bankCard
                    chRaw.contains("现金") -> PaymentChannel.cash
                    else -> null
                }
                val merchant = obj.optString("merchant").takeIf { it.isNotBlank() && it != "null" }
                val keyword = obj.optString("keyword").takeIf { it.isNotBlank() && it != "null" }
                val relatedTerms = buildList {
                    val arr = obj.optJSONArray("related_terms")
                    if (arr != null) {
                        for (i in 0 until minOf(arr.length(), 12)) {
                            val term = arr.optString(i).trim()
                            if (term.isNotEmpty() && term != "null") add(term)
                        }
                    }
                }
                val reasoning = obj.optString("reasoning").takeIf { it.isNotBlank() && it != "null" }.orEmpty()
                val amt = if (obj.has("amount") && !obj.isNull("amount")) obj.optDouble("amount", 0.0).takeIf { it > 0.0 } else null
                val title = obj.optString("title").takeIf { it.isNotBlank() && it != "null" }
                val isIncome = obj.optString("type").equals("income", ignoreCase = true)

                val spec = if (mode == "query" || startDate != null || merchant != null || catId != null || channel != null) {
                    LedgerQuerySpec(
                        intent = intent,
                        merchant = merchant,
                        categoryId = catId,
                        channel = channel,
                        startDate = startDate,
                        endDate = endDate,
                    )
                } else null

                AiBrainQueryPlan(
                    mode = mode,
                    correctedQuestion = corrected,
                    spec = spec,
                    keyword = keyword,
                    relatedTerms = relatedTerms,
                    reasoning = reasoning,
                    addAmount = amt,
                    addTitle = title,
                    addMerchant = merchant,
                    addCategoryId = catId,
                    addIsIncome = isIncome,
                )
            }.getOrNull()
        }
    }

    private fun isAdviceOrAnalysisQuestion(text: String): Boolean =
        text.contains("分析") || text.contains("建议") || text.contains("省钱") ||
            text.contains("评价") || text.contains("健康") || text.contains("为什么") ||
            text.contains("复盘") || text.contains("如何") || text.contains("怎么样") ||
            text.contains("怎么省") || text.contains("合理吗")

    private fun looksLikeStructuredLookup(text: String): Boolean =
        text.contains("多少") || text.contains("几笔") || text.contains("对比") ||
            text.contains("哪个") || text.contains("最大") || text.contains("最高") ||
            text.contains("最近一笔") || text.contains("今天") || text.contains("昨天") ||
            text.contains("本月") || text.contains("上月") || text.contains("这周")

    private fun entryDisplayName(entry: LedgerEntry): String {
        val generic = setOf(
            "未识别商户", "未识别对象", "自动记账", "微信", "微信支付", "支付宝", "银行", "银行卡", "钱包", "数字钱包", "其他应用",
            "BoC Pay", "BoC Pay+", "AlipayHK", "PayMe", "八达通", "八达通 Octopus", "中银香港", "中银香港 (BOCHK)", "汇丰香港 (HSBC HK)",
        )
        val merchant = entry.merchant.trim().takeIf { it.isNotBlank() && it !in generic }
        val title = entry.title.trim().takeIf { it.isNotBlank() && it !in generic }
        val counterparty = entry.counterpartyName.trim().takeIf { it.isNotBlank() && it !in generic }
        return when {
            merchant != null && title != null && !title.contains(merchant) && !merchant.contains(title) -> "$merchant ($title)"
            merchant != null -> merchant
            title != null -> title
            counterparty != null -> counterparty
            else -> entry.title.ifBlank { entry.merchant }.ifBlank { "消费记录" }
        }
    }

    private fun entryContainsTerm(entry: LedgerEntry, term: String): Boolean {
        val t = term.trim().lowercase()
        if (t.isBlank()) return false
        return entry.merchant.lowercase().contains(t) ||
            entry.title.lowercase().contains(t) ||
            entry.counterpartyName.lowercase().contains(t) ||
            entry.note.lowercase().contains(t) ||
            entry.tags.any { it.lowercase().contains(t) }
    }

    private fun buildMerchantDirectorySummary(book: LedgerBook, limit: Int = 12): String {
        return book.entries
            .sortedByDescending { it.occurredAt }
            .asSequence()
            .map { e -> e.merchant.ifBlank { e.title } to AppCategories.byId(e.categoryId).name }
            .filter { (name, _) -> name.isNotBlank() }
            .distinctBy { it.first }
            .take(limit)
            .joinToString("、") { (name, cat) -> "$name($cat)" }
    }

    private fun buildSemanticConceptReply(
        question: String,
        book: LedgerBook,
        clusters: List<SemanticConceptIndex.ConceptCluster>,
        hits: List<LedgerEntry>,
        outsideRecentWindow: Boolean = false,
    ): ChatAnswerResult? {
        if (clusters.isEmpty() || hits.isEmpty()) return null
        val conceptNames = clusters.joinToString(" / ") { it.name }
        val expenses = hits.filter { it.type == EntryType.expense }
        val sumCny = (if (expenses.isNotEmpty()) expenses else hits)
            .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
        val lines = hits.take(5).joinToString("\n") { e ->
            val dt = e.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
            val name = entryDisplayName(e)
            "• $dt $name ${Currencies.of(e.currency).format(e.amount)}（${AppCategories.byId(e.categoryId).name}）"
        }
        val windowPrefix = if (outsideRecentWindow) "近期几天内未找到，但在更早历史里" else ""
        val reply = "${windowPrefix}结合「$conceptNames」常识联想，找到 ${hits.size} 笔相关记录（合计 ${Currencies.cny.format(sumCny)}）：\n$lines"
        return ChatAnswerResult(
            replyText = reply,
            links = listOf(ChatLink("查看关联的 ${hits.size} 笔流水", hits.map { it.id })),
            brainNote = "常识联想「$conceptNames」· ${hits.size} 笔",
        )
    }

    private fun buildLedgerDigest(
        book: LedgerBook,
        matchedEntries: List<LedgerEntry> = emptyList(),
        includeMatchedSection: Boolean = true,
        compactMode: Boolean = false,
    ): String {
        val today = LocalDate.now()
        val ym = YearMonth.from(today)
        val monthEntries = book.entries.filter {
            YearMonth.from(it.occurredLocalDateTime().toLocalDate()) == ym
        }
        val monthExpense = monthEntries.filter { it.type == EntryType.expense }
            .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
        if (compactMode) {
            return "今天${today}，本月总支出${Currencies.cny.format(monthExpense)}（共${monthEntries.size}笔）。"
        }
        val yesterday = today.minusDays(1)
        val yesterdayExpenses = book.entries.filter {
            it.type == EntryType.expense && it.occurredLocalDateTime().toLocalDate() == yesterday
        }
        val todayExpenses = book.entries.filter {
            it.type == EntryType.expense && it.occurredLocalDateTime().toLocalDate() == today
        }
        val todayExpSum = todayExpenses.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
        val yesterdayExpSum = yesterdayExpenses.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
        val monthIncome = monthEntries.filter { it.type == EntryType.income }
            .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
        val topCats = monthEntries.filter { it.type == EntryType.expense }
            .groupBy { it.categoryId }
            .mapValues { (_, list) -> list.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 } }
            .entries.sortedByDescending { it.value }.take(3)
            .joinToString("、") { "${AppCategories.byId(it.key).name}${Currencies.cny.format(it.value)}" }
        val heroBudget = LedgerStatsEngine.overallHeroBudget(book, today)
        val subLoad = LedgerStatsEngine.subscriptionMonthlyLoad(book.subscriptions, book.settings)
        val netWorth = computeNetWorthCny(book)
        val recentLimit = if (matchedEntries.isNotEmpty()) 0 else 6
        val recentLines = if (recentLimit > 0) {
            book.entries.sortedByDescending { it.occurredAt }.take(recentLimit).joinToString("；") { e ->
                val d = e.occurredLocalDateTime().toLocalDate()
                "$d ${entryDisplayName(e)} ${Currencies.of(e.currency).format(e.amount)}(${AppCategories.byId(e.categoryId).name})"
            }
        } else {
            ""
        }

        return buildString {
            append("今天${today}（支出${todayExpenses.size}笔 ${Currencies.cny.format(todayExpSum)}），昨天${yesterday}（支出${yesterdayExpenses.size}笔 ${Currencies.cny.format(yesterdayExpSum)}）。")
            append("本月累计记录${monthEntries.size}笔，总支出${Currencies.cny.format(monthExpense)}，总收入${Currencies.cny.format(monthIncome)}，净结余${Currencies.cny.format(monthIncome - monthExpense)}。")
            if (topCats.isNotBlank()) append("本月前三分类：$topCats。")
            heroBudget?.let {
                val rem = it.limit - it.spent
                append("预算(${it.name})剩余${Currencies.cny.format(rem)}，剩余${it.daysLeft}天，日均建议${Currencies.cny.format(it.dailySafe)}。")
            }
            if (subLoad > 0.0) append("月固定订阅${Currencies.cny.format(subLoad)}。")
            if (book.assetAccounts.isNotEmpty()) append("净资产${Currencies.cny.format(netWorth)}。")
            if (recentLines.isNotBlank()) append("最近流水明细：$recentLines。")
            if (includeMatchedSection && matchedEntries.isNotEmpty()) {
                append("重点匹配流水：")
                matchedEntries.take(8).forEach { e ->
                    val d = e.occurredLocalDateTime().toLocalDate()
                    append("[$d ${entryDisplayName(e)} ${Currencies.of(e.currency).format(e.amount)}] ")
                }
            }
        }
    }

    private suspend fun generateOpenEndedLlmReply(
        question: String,
        book: LedgerBook,
        history: List<LedgerAiMessage>,
        onStreamChunk: ((String) -> Unit)? = null,
        matchedEntries: List<LedgerEntry> = emptyList(),
        extraGroundingFacts: String = "",
        compactDigest: Boolean = false,
        enableThinking: Boolean = false,
    ): String? {
        val model = aiEngine.activeChatModel(book.settings)
        val digest = buildLedgerDigest(
            book = book,
            matchedEntries = matchedEntries,
            includeMatchedSection = extraGroundingFacts.isBlank(),
            compactMode = compactDigest,
        )
        val recentTurns = history.takeLast(2).joinToString("\n") {
            val who = if (it.role == "user") "用户" else "助手"
            "$who：${it.text.take(60)}"
        }
        val sys = buildString {
            appendLine("你是「知账」本地隐私记账助手。请严格依据下方真实数据简洁准确作答，严禁编造或改动任何金额数字：")
            appendLine("账本：$digest")
            if (extraGroundingFacts.isNotBlank()) {
                appendLine(extraGroundingFacts.trim())
            }
        }
        val userPrompt = if (recentTurns.isNotBlank()) {
            "上文：\n$recentTurns\n\n问题：$question"
        } else {
            question
        }
        val tokenBudget = if (enableThinking) 220 else 130
        if (onStreamChunk == null) {
            return aiEngine.generateOnce(
                model = model,
                systemPrompt = sys,
                userPrompt = userPrompt,
                maxTokens = tokenBudget,
                temperature = 0.25,
                noThink = !enableThinking,
            )
        }
        val acc = StringBuilder()
        aiEngine.streamChat(
            model = model,
            systemPrompt = sys,
            userPrompt = userPrompt,
            maxTokens = tokenBudget,
            temperature = 0.25,
            noThink = !enableThinking,
        ).collect { token ->
            acc.append(token)
            val cleaned = LocalAiEngine.cleanVisibleOutput(acc.toString())
            if (cleaned.isNotBlank()) onStreamChunk(cleaned)
        }
        return LocalAiEngine.cleanVisibleOutput(acc.toString()).takeIf { it.isNotBlank() }
    }

    private fun handleSpecialTopicQuestion(text: String, book: LedgerBook): ChatAnswerResult? {
        val lower = text.lowercase()
        val today = LocalDate.now()
        val ym = YearMonth.from(today)
        val monthEntries = book.entries.filter {
            YearMonth.from(it.occurredLocalDateTime().toLocalDate()) == ym
        }

        // Greeting / small talk
        val isGreeting = lower in setOf("你好", "hi", "hello", "嗨", "哈喽", "在吗", "早", "晚上好") ||
            text.contains("你是谁") || text.contains("介绍一下你")
        if (isGreeting) {
            val monthExp = monthEntries.filter { it.type == EntryType.expense }
                .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
            val monthCount = monthEntries.size
            val budget = LedgerStatsEngine.overallHeroBudget(book, today)
            val reply = buildString {
                append("你好！我是知账本地记账助手，所有账本数据仅保存在你的手机本地。")
                if (monthCount > 0) {
                    append("\n截至今天，本月已记录 $monthCount 笔流水，累计支出 ${Currencies.cny.format(monthExp)}。")
                    budget?.let {
                        val rem = (it.limit - it.spent).coerceAtLeast(0.0)
                        append("「${it.name}」还剩 ${Currencies.cny.format(rem)}，每天可安心花 ${Currencies.cny.format(it.dailySafe)}。")
                    }
                } else {
                    append("\n现在就可以对我说「今天午饭花了35元」快速记账，或者问我消费与预算情况。")
                }
            }
            return ChatAnswerResult(replyText = reply, usedRuleFastPath = true)
        }

        // Income overview
        if ((text.contains("收入") || text.contains("赚了") || text.contains("工资") || text.contains("进账")) &&
            !text.contains("记一笔")
        ) {
            val incomes = monthEntries.filter { it.type == EntryType.income }
            val allIncomes = book.entries.filter { it.type == EntryType.income }
            val mSum = incomes.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
            val totalSum = allIncomes.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
            val reply = if (incomes.isNotEmpty()) {
                "本月共收到 ${incomes.size} 笔收入，合计 ${Currencies.cny.format(mSum)}（历史累计收入 ${Currencies.cny.format(totalSum)}）。"
            } else if (allIncomes.isNotEmpty()) {
                "本月暂未记录收入；历史累计共 ${allIncomes.size} 笔收入，合计 ${Currencies.cny.format(totalSum)}。"
            } else {
                "账本里还没有收入记录，可以说「今天发工资8000元」来记一笔。"
            }
            return ChatAnswerResult(
                replyText = reply,
                links = if (incomes.isNotEmpty()) listOf(ChatLink("查看本月收入", incomes.map { it.id })) else emptyList(),
                usedRuleFastPath = true,
            )
        }

        // Subscriptions
        if (text.contains("订阅") || text.contains("会员") || text.contains("固定扣费") || text.contains("月租")) {
            val activePlans = book.subscriptions.filter { it.active }
            val load = LedgerStatsEngine.subscriptionMonthlyLoad(book.subscriptions, book.settings)
            val reply = if (activePlans.isEmpty()) {
                "当前还没有登记周期订阅（如视频会员、iCloud、话费等），可在「计划」页添加以提前预警续费。"
            } else {
                val names = activePlans.take(4).joinToString("、") { it.name }
                "目前共有 ${activePlans.size} 项生效订阅（$names），折合每月固定支出约 ${Currencies.cny.format(load)}。"
            }
            return ChatAnswerResult(
                replyText = reply,
                links = listOf(ChatLink("前往计划页管理订阅", targetTab = "plan")),
                usedRuleFastPath = true,
            )
        }

        // Asset accounts & net worth
        if (text.contains("资产") || text.contains("余额") || text.contains("账户")) {
            if (book.assetAccounts.isEmpty()) {
                return ChatAnswerResult(
                    replyText = "你还没有建立资产账户（如银行卡、微信零钱、支付宝余额），可在设置中添加后自动追踪净资产。",
                    usedRuleFastPath = true,
                )
            }
            val netWorth = computeNetWorthCny(book)
            val topAcc = book.assetAccounts
                .map { acc -> acc to accountBalanceCny(acc, book) }
                .sortedByDescending { it.second }
                .take(3)
                .joinToString("、") { (acc, bal) -> "${acc.name} ${Currencies.cny.format(bal)}" }
            return ChatAnswerResult(
                replyText = "当前登记 ${book.assetAccounts.size} 个账户，净资产约为 ${Currencies.cny.format(netWorth)}（主要分布：$topAcc）。",
                usedRuleFastPath = true,
            )
        }

        // Savings goals
        if (text.contains("目标") || text.contains("存钱") || text.contains("攒钱")) {
            if (book.goals.isEmpty()) {
                return ChatAnswerResult(
                    replyText = "当前还没有设立攒钱目标，可以在「计划」页创建一个目标（如旅行基金、备用金）来追踪进度。",
                    links = listOf(ChatLink("前往计划页", targetTab = "plan")),
                    usedRuleFastPath = true,
                )
            }
            val goalLines = book.goals.take(3).joinToString("\n") { g ->
                val pct = if (g.targetAmount > 0) ((g.currentAmount / g.targetAmount) * 100).toInt().coerceIn(0, 999) else 0
                "• ${g.name}：已存 ${Currencies.cny.format(g.currentAmount)} / ${Currencies.cny.format(g.targetAmount)}（$pct%）"
            }
            return ChatAnswerResult(
                replyText = "你的攒钱目标进度：\n$goalLines",
                links = listOf(ChatLink("打开计划页", targetTab = "plan")),
                usedRuleFastPath = true,
            )
        }

        // Semantic + existence check: handles both "X有消费吗" AND natural phrasings like
        // "最近是不是有吃关于汉堡的店", "最近有没有喝过咖啡", "我是不是买过药"
        val existenceMatch = Regex("""^(.{1,16}?)(?:有没有消费|有消费吗|消费了吗|有花钱吗|花钱了吗|有支出吗|有记录吗)[？?！!。]?$""").find(text)
        val naturalExperienceMatch = if (existenceMatch == null) {
            Regex("""(?:是不是|有没有|有没|曾否|是否)(?:有)?(?:吃过?|喝过?|买过?|去过?|点过?|坐过?|寄过?|用过?)(?:关于|有关)?(.{1,18})""").find(text)
        } else null
        if (existenceMatch != null && parseQueryByRules(text) == null) {
            val subject = existenceMatch.groupValues[1].trim()
                .removePrefix("最近").removePrefix("我在").removePrefix("在").trim()
            val directHits = if (subject.isNotBlank()) {
                book.entries.filter { entryContainsTerm(it, subject) }.sortedByDescending { it.occurredAt }
            } else emptyList()
            val conceptClusters = SemanticConceptIndex.matchClusters(subject)
            val hits = if (directHits.isNotEmpty()) directHits else searchFuzzy(subject, book, limit = 6)

            if (directHits.isNotEmpty()) {
                val sumCny = hits.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                val preview = hits.take(5).joinToString("\n") { e ->
                    val dt = e.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                    "• $dt ${entryDisplayName(e)} ${Currencies.of(e.currency).format(e.amount)}"
                }
                return ChatAnswerResult(
                    replyText = "找到关于「$subject」的 ${hits.size} 笔记录（合计 ${Currencies.cny.format(sumCny)}）：\n$preview",
                    links = listOf(ChatLink("查看这 ${hits.size} 笔流水", hits.map { it.id })),
                    usedRuleFastPath = true,
                )
            }
            if (hits.isNotEmpty() && conceptClusters.isNotEmpty()) {
                buildSemanticConceptReply(text, book, conceptClusters, hits)?.let { return it.copy(usedRuleFastPath = true) }
            }

            val yest = today.minusDays(1)
            val yestEntries = book.entries.filter { it.occurredLocalDateTime().toLocalDate() == yest }
            val yestExp = yestEntries.filter { it.type == EntryType.expense }
                .sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
            val yestHint = if (subject in setOf("粘贴", "昨天", "昨", "昨晚", "作天", "做天")) {
                if (yestEntries.isEmpty()) "\n（如果你是想查「昨天」，昨天 ${yest} 没有任何消费记录。）"
                else "\n（如果你是想查「昨天」，昨天 ${yest} 共 ${yestEntries.size} 笔记录，支出 ${Currencies.cny.format(yestExp)}。）"
            } else ""
            return ChatAnswerResult(
                replyText = "账本里没有找到与「${subject.ifBlank { text }}」相关的消费记录。$yestHint".trim(),
                links = if (yestHint.isNotBlank() && yestEntries.isNotEmpty()) {
                    listOf(ChatLink("查看昨天 ${yestEntries.size} 笔流水", yestEntries.map { it.id }))
                } else emptyList(),
                usedRuleFastPath = true,
            )
        }
        if (naturalExperienceMatch != null) {
            val subject = naturalExperienceMatch.groupValues[1]
                .replace(Regex("""[的店餐家啊吗呢？?!！。]"""), " ")
                .trim()
            val clusters = SemanticConceptIndex.matchClusters(text)
            val hits = searchFuzzy(text, book, limit = 6, extraTerms = clusters.flatMap { it.allTerms })
            if (hits.isNotEmpty()) {
                buildSemanticConceptReply(text, book, clusters, hits)?.let {
                    return it.copy(usedRuleFastPath = true)
                }
                val sumCny = hits.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                val lines = hits.take(5).joinToString("\n") { e ->
                    val dt = e.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                    "• $dt ${entryDisplayName(e)} ${Currencies.of(e.currency).format(e.amount)}"
                }
                return ChatAnswerResult(
                    replyText = "找到了与「${subject.ifBlank { text }}」相关的 ${hits.size} 笔记录（合计 ${Currencies.cny.format(sumCny)}）：\n$lines",
                    links = listOf(ChatLink("查看这 ${hits.size} 笔流水", hits.map { it.id })),
                    usedRuleFastPath = true,
                )
            }
            val conceptDesc = if (clusters.isNotEmpty()) "（已关联 ${clusters.joinToString("/") { it.name }}）" else ""
            return ChatAnswerResult(
                replyText = "账本里暂未查到「${subject.ifBlank { text }}」$conceptDesc 相关消费记录。",
                usedRuleFastPath = true,
            )
        }

        // Financial health / analysis / saving advice
        if (isAdviceOrAnalysisQuestion(text)) {
            return buildDynamicOfflineReply(text, book)
        }

        return null
    }

    private fun accountBalanceCny(acc: com.aline.jier.jier.model.AssetAccount, book: LedgerBook): Double {
        var bal = acc.initialBalance
        for (e in book.entries) {
            if (e.channel == acc.channel) {
                val cny = Currencies.entryAmountInCny(e, book.settings, useNetAmount = false) ?: 0.0
                when (e.type) {
                    EntryType.income -> bal += cny
                    EntryType.expense -> bal -= cny
                    EntryType.transfer -> Unit
                }
            }
        }
        return bal
    }

    private fun computeNetWorthCny(book: LedgerBook): Double =
        book.assetAccounts.sumOf { accountBalanceCny(it, book) }

    private fun buildDynamicOfflineReply(question: String, book: LedgerBook): ChatAnswerResult {
        val today = LocalDate.now()
        val ym = YearMonth.from(today)
        val monthExpenses = book.entries.filter {
            it.type == EntryType.expense && YearMonth.from(it.occurredLocalDateTime().toLocalDate()) == ym
        }
        val monthIncome = book.entries.filter {
            it.type == EntryType.income && YearMonth.from(it.occurredLocalDateTime().toLocalDate()) == ym
        }.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }

        if (book.entries.isEmpty()) {
            return ChatAnswerResult(
                replyText = "当前账本还是空的，所以无法为你做数据复盘。你可以点击下方加号或直接对我说「午饭花了28元」记下第一笔！",
                usedRuleFastPath = true,
            )
        }

        val monthSum = monthExpenses.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
        val topCategory = monthExpenses.groupBy { it.categoryId }
            .mapValues { (_, l) -> l.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 } }
            .maxByOrNull { it.value }
        val topMerchant = monthExpenses.filter { it.merchant.isNotBlank() }
            .groupBy { it.merchant }
            .mapValues { (_, l) -> l.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 } }
            .maxByOrNull { it.value }
        val budget = LedgerStatsEngine.overallHeroBudget(book, today)
        val anomalies = LedgerStatsEngine.detectAnomalies(book, today)

        val advice = buildString {
            appendLine("根据你的真实账本数据（针对「${question.take(18)}」）：")
            if (monthExpenses.isNotEmpty()) {
                val dailyAvg = monthSum / today.dayOfMonth.coerceAtLeast(1)
                appendLine("• 本月共支出 ${monthExpenses.size} 笔，合计 ${Currencies.cny.format(monthSum)}（日均 ${Currencies.cny.format(dailyAvg)}），本月收入 ${Currencies.cny.format(monthIncome)}。")
                topCategory?.let {
                    val share = if (monthSum > 0) ((it.value / monthSum) * 100).toInt() else 0
                    appendLine("• 花费最多的是「${AppCategories.byId(it.key).name}」(${Currencies.cny.format(it.value)}，占比 $share%)。")
                }
                topMerchant?.let {
                    appendLine("• 高频/大额商户第一位是「${it.key}」（累计 ${Currencies.cny.format(it.value)}）。")
                }
            } else {
                appendLine("• 本月暂未产生支出记录，累计历史共 ${book.entries.size} 笔流水。")
            }
            budget?.let {
                val rem = (it.limit - it.spent).coerceAtLeast(0.0)
                appendLine("• 预算「${it.name}」还剩 ${Currencies.cny.format(rem)}，剩余 ${it.daysLeft} 天建议每日控制在 ${Currencies.cny.format(it.dailySafe)} 内。")
            }
            if (anomalies.isNotEmpty()) {
                append("• 提醒：近期有 ${anomalies.size} 笔消费波动可进一步核对。")
            } else if (!aiEngine.isReady(book.settings)) {
                append("提示：安装本地Gemma模型后，此处可进行更自然的自由对话与深度原因分析。")
            }
        }.trim()

        val links = if (monthExpenses.isNotEmpty()) {
            listOf(ChatLink("查看本月 ${monthExpenses.size} 笔支出", monthExpenses.map { it.id }))
        } else {
            listOf(ChatLink("查看洞察图表", targetTab = "insights"))
        }
        return ChatAnswerResult(
            replyText = advice,
            links = links,
            usedRuleFastPath = true,
        )
    }

    private fun detectWriteAction(text: String, book: LedgerBook): PendingChatAction? {
        // Delete intent: "删掉/删除 ... 昨天/星巴克/35"
        if (text.contains("删除") || text.contains("删掉") || text.contains("去掉那笔")) {
            val nlp = NlpParser.parse(text)
            val candidate = findBestMatchingEntry(text, nlp.merchant, nlp.amount, book.entries)
            if (candidate != null) return PendingChatAction.Delete(candidate)
        }
        // Update category intent: "把...改成餐饮" / "分类改为出行"
        if ((text.contains("改成") || text.contains("改为") || text.contains("归类为")) &&
            !text.startsWith("记")
        ) {
            val targetCat = AppCategories.allWith(book.settings).firstOrNull { text.contains(it.name) }
            if (targetCat != null) {
                val nlp = NlpParser.parse(text)
                val candidate = findBestMatchingEntry(text, nlp.merchant, nlp.amount, book.entries)
                if (candidate != null) return PendingChatAction.UpdateCategory(candidate, targetCat.id)
            }
        }
        // Add intent: explicit "记一笔/帮我记/记录" OR conversational "午饭花了35，打车15"
        val looksLikeRecord = text.contains("记一笔") || text.contains("帮我记") || text.contains("记账") ||
            ((text.contains("花了") || text.contains("买了") || text.contains("吃了") || text.contains("喝了") ||
                text.contains("打车") || text.contains("收到") || text.contains("发工资") || text.contains("到账")) &&
                !text.contains("多少") && !text.contains("几笔") && !text.contains("吗") && !text.contains("？") && !text.contains("?"))

        if (!looksLikeRecord) return null

        val segments = text.split(Regex("""[,，;；\n]|以及|还有""")).map { it.trim() }.filter { it.isNotBlank() }
        val drafts = segments.mapNotNull { seg ->
            val parsed = NlpParser.parse(seg)
            val amt = parsed.amount ?: return@mapNotNull null
            val catId = parsed.categoryId ?: if (parsed.isIncome) "salary" else "daily"
            val cat = AppCategories.byId(catId)
            val title = buildString {
                if (parsed.merchant.isNotBlank()) append(parsed.merchant)
                if (parsed.item.isNotBlank()) {
                    if (isNotEmpty()) append(" ")
                    append(parsed.item)
                }
                if (isEmpty()) append(cat.name)
            }
            TransactionDraft(
                title = title,
                merchant = parsed.merchant.ifBlank { title },
                amount = amt,
                categoryId = catId,
                type = if (parsed.isIncome) EntryType.income else EntryType.expense,
                occurredDate = parsed.date?.toLocalDate() ?: LocalDate.now(),
                note = "AI 对话速记",
            )
        }
        return if (drafts.isNotEmpty()) PendingChatAction.Add(drafts) else null
    }

    private fun findBestMatchingEntry(
        text: String,
        merchant: String,
        amount: Double?,
        entries: List<LedgerEntry>,
    ): LedgerEntry? {
        return entries.sortedByDescending { it.occurredAt }.firstOrNull { e ->
            val merchantHit = merchant.isNotBlank() && MerchantCanonicalizer.matchesMerchantFilter(e, merchant)
            val amountHit = amount != null && abs(e.amount - amount) < 0.01
            val canonicalEntryMerchant = MerchantCanonicalizer.groupKey(e)
            val textHit = (e.merchant.isNotBlank() && text.contains(e.merchant, true)) ||
                (canonicalEntryMerchant.isNotBlank() && text.contains(canonicalEntryMerchant, true))
            (merchantHit || textHit) && (amount == null || amountHit) || (amount != null && amountHit && text.contains("刚才"))
        }
    }

    fun parseQueryByRules(raw: String, settings: VaultSettings? = null): LedgerQuerySpec? {
        val text = raw.trim().trimEnd('?', '？', '!', '！', '。', '，', ',', '~', '～').trim()
        if (text.isEmpty()) return null
        val today = LocalDate.now()
        val categories = AppCategories.allWith(settings)

        // Budget & Anomaly fast intents
        if (text.contains("预算") && (text.contains("剩") || text.contains("多少") || text.contains("超") || text.contains("能花"))) {
            return LedgerQuerySpec(intent = QueryIntent.budget_status)
        }
        if (text.contains("异常") || text.contains("重复扣款") || text.contains("涨价")) {
            return LedgerQuerySpec(intent = QueryIntent.anomalies)
        }

        val isCompareVsLastMonthOnly = (text.contains("对比") || text.contains("相比")) &&
            (text.contains("上个月") || text.contains("上月") || text.contains("上期")) &&
            !text.contains("本月") && !text.contains("这个月")

        // Date window extraction
        var startDate: LocalDate? = null
        var endDate: LocalDate? = null
        var hasExplicitDate = true
        when {
            isCompareVsLastMonthOnly -> {
                val ym = YearMonth.from(today)
                startDate = ym.atDay(1); endDate = today
            }
            text.contains("今天") || text.contains("今日") -> {
                startDate = today; endDate = today
            }
            text.contains("昨天") || text.contains("昨日") -> {
                startDate = today.minusDays(1); endDate = today.minusDays(1)
            }
            text.contains("前天") -> {
                startDate = today.minusDays(2); endDate = today.minusDays(2)
            }
            text.contains("本周") || text.contains("这周") -> {
                startDate = today.minusDays((today.dayOfWeek.value - 1).toLong())
                endDate = today
            }
            text.contains("上周") -> {
                val thisMon = today.minusDays((today.dayOfWeek.value - 1).toLong())
                startDate = thisMon.minusWeeks(1)
                endDate = thisMon.minusDays(1)
            }
            text.contains("本月") || text.contains("这个月") -> {
                val ym = YearMonth.from(today)
                startDate = ym.atDay(1); endDate = today
            }
            text.contains("上个月") || text.contains("上月") -> {
                val ym = YearMonth.from(today).minusMonths(1)
                startDate = ym.atDay(1); endDate = ym.atEndOfMonth()
            }
            text.contains("今年") -> {
                startDate = LocalDate.of(today.year, 1, 1); endDate = today
            }
            else -> {
                val recentDays = Regex("""最近(\d{1,3})天""").find(text)?.groupValues?.getOrNull(1)?.toLongOrNull()
                if (recentDays != null && recentDays > 0) {
                    startDate = today.minusDays(recentDays - 1)
                    endDate = today
                } else {
                    hasExplicitDate = false
                }
            }
        }

        // Follow-up patterns
        val isTimeFollowUp = text in listOf("什么时间", "什么时候", "几号", "哪天", "几点") || text.contains("什么时间")
        val isPeriodFollowUp = text.endsWith("呢") && (hasExplicitDate || text.length <= 8)
        if (isTimeFollowUp) {
            return LedgerQuerySpec(continueContext = true, intent = QueryIntent.find, askTimeOnly = true)
        }

        // Category & channel
        val catId = categories.firstOrNull { text.contains(it.name) }?.id
        val channel = when {
            text.contains("微信") -> PaymentChannel.wechatPay
            text.contains("支付宝") -> PaymentChannel.alipay
            text.contains("银行卡") -> PaymentChannel.bankCard
            text.contains("现金") -> PaymentChannel.cash
            else -> null
        }

        // Amount target: e.g. "78的消费记录" / "花了78元"
        val amountTarget = Regex("""(?:有个|一笔|金额)?\s*([0-9]+(?:\.[0-9]+)?)\s*(?:元|块|的消费|的记录)""")
            .find(text)?.groupValues?.getOrNull(1)?.toDoubleOrNull()

        val isCheckSpendingPhrase = text.contains("有消费") || text.contains("消费了吗") ||
            text.contains("有花钱") || text.contains("花钱了吗") ||
            text.contains("买了什么") || text.contains("花了什么") ||
            text.contains("有支出") || text.contains("记录吗") ||
            text.contains("最近有什么消费")

        // Merchant extraction if "在X花了" or "这个月X花了多少" or "X呢"
        val nonMerchantWords = setOf(
            "一共", "总共", "累计", "合计", "总计", "我", "自己", "咱们",
            "微信", "支付宝", "银行卡", "现金", "今天", "昨天", "前天",
            "本周", "这周", "上周", "本月", "这个月", "上个月", "上月", "今年",
            "对比上个月", "对比上月", "相比上个月", "相比上月", "对比上期",
        )
        val bareMerchantCandidate = if (!isCheckSpendingPhrase) {
            Regex(
                """^(?:今天|今日|昨天|昨日|前天|本周|这周|上周|本月|这个月|上个月|上月|今年|最近\d{1,3}天)?(?:我在|在|去)?([A-Za-z0-9\u4e00-\u9fa5\-]{2,12}?)(?:一共|总共|累计)?(?:花了|消费了|买了|吃了|喝了)""",
            ).find(text)?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { m -> m !in nonMerchantWords && !m.endsWith("有") && categories.none { it.name == m } }
        } else null

        val merchant = Regex("""(?:我在|在|去)([^\s花了多少几笔最近有]{2,10}?)(?:花了|消费|买|吃)""").find(text)
            ?.groupValues?.getOrNull(1)
            ?.takeIf { m -> m !in nonMerchantWords && categories.none { it.name == m } }
            ?: bareMerchantCandidate
            ?: if (isPeriodFollowUp && !hasExplicitDate && catId == null && channel == null) {
                text.removeSuffix("呢").trim().takeIf {
                    it.length in 2..10 && it !in nonMerchantWords && categories.none { c -> c.name == it }
                }
            } else null

        val intent = when {
            text.contains("对比") || text.contains("相比") -> QueryIntent.compare
            text.contains("最近一笔") || text.contains("最后一笔") -> QueryIntent.latest
            text.contains("哪个商户") || text.contains("哪家") || text.contains("花最多") && text.contains("店") -> QueryIntent.top_merchant
            text.contains("哪个分类") || text.contains("哪类") || text.contains("什么花最多") -> QueryIntent.top_category
            text.contains("汇总") || text.contains("月报") || text.contains("总结") -> QueryIntent.monthly_summary
            text.contains("平均") -> QueryIntent.average
            text.contains("几笔") || text.contains("几次") -> QueryIntent.count
            amountTarget != null || text.contains("找") || (isCheckSpendingPhrase && (hasExplicitDate || catId != null || channel != null || merchant != null || text.contains("最近"))) -> QueryIntent.find
            text.contains("多少") || isPeriodFollowUp -> QueryIntent.sum
            else -> return null
        }

        val defaultStart = if (!hasExplicitDate && !isPeriodFollowUp && intent in setOf(QueryIntent.sum, QueryIntent.count, QueryIntent.average, QueryIntent.top_category, QueryIntent.top_merchant, QueryIntent.monthly_summary)) {
            YearMonth.from(today).atDay(1)
        } else startDate
        val defaultEnd = if (!hasExplicitDate && !isPeriodFollowUp && defaultStart != null) today else endDate

        return LedgerQuerySpec(
            continueContext = isPeriodFollowUp ||
                (isCompareVsLastMonthOnly && merchant == null && catId == null) ||
                (merchant == null && catId == null && hasExplicitDate && text.length <= 6),
            intent = intent,
            merchant = merchant,
            categoryId = catId,
            channel = channel,
            amountTarget = amountTarget,
            startDate = defaultStart,
            endDate = defaultEnd,
        )
    }

    private suspend fun parseQueryWithLlm(question: String, book: LedgerBook): LedgerQuerySpec? {
        val model = aiEngine.activeChatModel(book.settings)
        val today = LocalDate.now().toString()
        val sys = "你是记账查询解析器。把用户这句话转成一行 JSON，不要解释、不要多余文字：" +
            "{\"continue_context\":false,\"intent\":\"sum\",\"merchant\":null,\"category\":null,\"channel\":null,\"start_date\":null,\"end_date\":null,\"limit\":null}" +
            "\nintent 只能取：sum|count|average|compare|top_merchant|top_category|latest|monthly_summary|find|fuzzy" +
            "\n今天是 $today。日期写成 yyyy-MM-dd。"
        val raw = aiEngine.generateOnce(model, sys, question, maxTokens = 90, temperature = 0.0, stopOnCompleteJson = true) ?: return null
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching {
            val obj = JSONObject(raw.substring(start, end + 1))
            val intentStr = obj.optString("intent")
            val intent = QueryIntent.entries.firstOrNull { it.name == intentStr } ?: return null
            val catRaw = obj.optString("category").takeIf { it.isNotBlank() && it != "null" }
            val catId = AppCategories.byNameOrId(catRaw)?.id
            val chRaw = obj.optString("channel").takeIf { it.isNotBlank() && it != "null" }
            val channel = when {
                chRaw == null -> null
                chRaw.contains("微信") -> PaymentChannel.wechatPay
                chRaw.contains("支付宝") -> PaymentChannel.alipay
                chRaw.contains("银行") -> PaymentChannel.bankCard
                chRaw.contains("现金") -> PaymentChannel.cash
                else -> null
            }
            LedgerQuerySpec(
                continueContext = obj.optBoolean("continue_context", false),
                intent = intent,
                merchant = obj.optString("merchant").takeIf { it.isNotBlank() && it != "null" },
                categoryId = catId,
                channel = channel,
                startDate = parseFlexDate(obj.optString("start_date")),
                endDate = parseFlexDate(obj.optString("end_date")),
                limit = obj.optInt("limit", 0).takeIf { it > 0 },
            )
        }.getOrNull()
    }

    private fun parseFlexDate(raw: String?): LocalDate? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty() || s == "null") return null
        val norm = s.replace('/', '-').replace('.', '-')
        return runCatching { LocalDate.parse(norm) }.getOrElse {
            runCatching { YearMonth.parse(norm).atDay(1) }.getOrNull()
        }
    }

    private suspend fun executeQuerySpec(
        spec: LedgerQuerySpec,
        book: LedgerBook,
        allowModelPolish: Boolean,
    ): ChatAnswerResult {
        if (spec.intent == QueryIntent.budget_status) {
            val hero = LedgerStatsEngine.overallHeroBudget(book)
            if (hero == null && book.budgets.isEmpty()) {
                return ChatAnswerResult(
                    replyText = "你还没有设置预算信封，可以在「计划」页创建一个月度总预算或分类预算。",
                    links = listOf(ChatLink("前往计划页设置预算", targetTab = "plan")),
                )
            }
            val lines = buildString {
                hero?.let {
                    appendLine("${it.name}：已花 ${Currencies.cny.format(it.spent)} / 上限 ${Currencies.cny.format(it.limit)}，还剩 ${Currencies.cny.format((it.limit - it.spent).coerceAtLeast(0.0))}。")
                    append("距离期末还有 ${it.daysLeft} 天，建议每日安全消费不超过 ${Currencies.cny.format(it.dailySafe)}。")
                }
            }
            return ChatAnswerResult(
                replyText = lines.ifBlank { "当前共有 ${book.budgets.size} 个预算信封正在追踪中。" },
                links = listOf(ChatLink("查看预算详情", targetTab = "plan")),
            )
        }

        if (spec.intent == QueryIntent.anomalies) {
            val alerts = LedgerStatsEngine.detectAnomalies(book)
            if (alerts.isEmpty()) {
                return ChatAnswerResult("最近 60 天未检测到重复扣款或异常波动消费。")
            }
            val text = alerts.joinToString("\n") { "• [${it.kind.label}] ${it.summary}" }
            return ChatAnswerResult(
                replyText = "检测到 ${alerts.size} 条需要关注的消费波动：\n$text",
                links = listOf(ChatLink("查看相关流水", alerts.map { it.entry.id })),
            )
        }

        val filtered = filterEntries(spec, book.entries)
        val rangeLabel = when {
            spec.startDate != null && spec.endDate != null && spec.startDate == spec.endDate -> spec.startDate.toString()
            spec.startDate != null && spec.endDate != null -> "${spec.startDate} 至 ${spec.endDate}"
            else -> "全部时间"
        }

        if (spec.askTimeOnly) {
            val first = filtered.firstOrNull()
                ?: return ChatAnswerResult("未找到对应流水的发生时间。")
            val dt = first.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"))
            return ChatAnswerResult(
                replyText = "「${first.title.ifBlank { first.merchant }}」发生在 $dt（${Currencies.of(first.currency).format(first.amount)}）。",
                links = listOf(ChatLink("查看该笔流水", listOf(first.id))),
            )
        }

        return when (spec.intent) {
            QueryIntent.latest -> {
                val latest = filtered.firstOrNull()
                    ?: return ChatAnswerResult("在「$rangeLabel」范围内还没有流水记录。")
                val dt = latest.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                ChatAnswerResult(
                    replyText = "最近一笔是 $dt 的「${latest.title.ifBlank { latest.merchant }}」，金额 ${Currencies.of(latest.currency).format(latest.amount)}（${AppCategories.byId(latest.categoryId).name}）。",
                    links = listOf(ChatLink("打开该笔流水", listOf(latest.id))),
                )
            }
            QueryIntent.count -> {
                val expenses = filtered.filter { it.type == EntryType.expense && !it.isFullyRefunded }
                ChatAnswerResult(
                    replyText = "在 $rangeLabel 共有 ${expenses.size} 笔支出记录。",
                    links = if (expenses.isNotEmpty()) listOf(ChatLink("查看这 ${expenses.size} 笔流水", expenses.map { it.id })) else emptyList(),
                )
            }
            QueryIntent.average -> {
                val expenses = filtered.filter { it.type == EntryType.expense && !it.isFullyRefunded }
                if (expenses.isEmpty()) return ChatAnswerResult("在 $rangeLabel 暂无支出记录。")
                val sum = expenses.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                val avg = sum / expenses.size
                ChatAnswerResult(
                    replyText = "$rangeLabel 共 ${expenses.size} 笔支出，平均每笔 ${Currencies.cny.format(avg)}。",
                    links = listOf(ChatLink("查看 ${expenses.size} 笔明细", expenses.map { it.id })),
                )
            }
            QueryIntent.top_category -> {
                val expenses = filtered.filter { it.type == EntryType.expense }
                if (expenses.isEmpty()) return ChatAnswerResult("在 $rangeLabel 暂无支出记录。")
                val top = expenses.groupBy { it.categoryId }
                    .mapValues { (_, list) -> list.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 } }
                    .entries.sortedByDescending { it.value }.take(3)
                val desc = top.joinToString("、") { "${AppCategories.byId(it.key).name} ${Currencies.cny.format(it.value)}" }
                ChatAnswerResult(
                    replyText = "$rangeLabel 支出最高的分类：$desc。",
                    links = listOf(ChatLink("查看全部 ${expenses.size} 笔流水", expenses.map { it.id })),
                )
            }
            QueryIntent.top_merchant -> {
                val expenses = filtered.filter { it.type == EntryType.expense && it.merchant.isNotBlank() }
                if (expenses.isEmpty()) return ChatAnswerResult("在 $rangeLabel 暂无可统计的商户消费。")
                val top = expenses.groupBy { MerchantCanonicalizer.groupKey(it) }
                    .filterKeys { it.isNotBlank() }
                    .mapValues { (_, list) -> list.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 } }
                    .entries.sortedByDescending { it.value }.take(3)
                val desc = top.joinToString("、") { "${it.key} ${Currencies.cny.format(it.value)}" }
                ChatAnswerResult(
                    replyText = "$rangeLabel 花费最多的商户：$desc。",
                    links = listOf(ChatLink("查看明细", expenses.map { it.id })),
                )
            }
            QueryIntent.compare -> {
                val s = spec.startDate ?: YearMonth.now().atDay(1)
                val e = spec.endDate ?: LocalDate.now()
                val span = ChronoUnit.DAYS.between(s, e) + 1
                val prevEnd = s.minusDays(1)
                val prevStart = prevEnd.minusDays(span - 1)
                val curEntries = filterEntries(spec.copy(startDate = s, endDate = e), book.entries).filter { it.type == EntryType.expense }
                val prevEntries = filterEntries(spec.copy(startDate = prevStart, endDate = prevEnd), book.entries).filter { it.type == EntryType.expense }
                val curSum = curEntries.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                val prevSum = prevEntries.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                val delta = curSum - prevSum
                val pct = if (prevSum > 0) ((delta / prevSum) * 100).toInt() else 0
                val trend = when {
                    prevSum <= 0 -> "上一周期暂无数据"
                    delta > 0 -> "增长 $pct%（多花 ${Currencies.cny.format(delta)}）"
                    delta < 0 -> "下降 ${abs(pct)}%（少花 ${Currencies.cny.format(abs(delta))}）"
                    else -> "与上一周期持平"
                }
                ChatAnswerResult(
                    replyText = "$rangeLabel 支出 ${Currencies.cny.format(curSum)}（${curEntries.size} 笔），对比上一周期（$prevStart 至 $prevEnd，${Currencies.cny.format(prevSum)}）：$trend。",
                    links = if (curEntries.isNotEmpty()) listOf(ChatLink("查看本期 ${curEntries.size} 笔流水", curEntries.map { it.id })) else emptyList(),
                )
            }
            QueryIntent.monthly_summary -> {
                val expenses = filtered.filter { it.type == EntryType.expense }
                val incomes = filtered.filter { it.type == EntryType.income }
                val expSum = expenses.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                val incSum = incomes.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                val topCats = expenses.groupBy { it.categoryId }
                    .mapValues { (_, l) -> l.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 } }
                    .entries.sortedByDescending { it.value }.take(3)
                    .joinToString("、") { "${AppCategories.byId(it.key).name} ${Currencies.cny.format(it.value)}" }
                val foreignNote = Currencies.foreignCurrencyNote(expenses, book.settings)
                val summary = buildString {
                    append("$rangeLabel 汇总：支出 ${Currencies.cny.format(expSum)}（${expenses.size} 笔），收入 ${Currencies.cny.format(incSum)}。")
                    if (topCats.isNotBlank()) append(" 前三大分类：$topCats。")
                    if (foreignNote.isNotBlank()) append(" $foreignNote")
                }
                ChatAnswerResult(
                    replyText = summary,
                    links = if (expenses.isNotEmpty()) listOf(ChatLink("查看本期流水", expenses.map { it.id })) else emptyList(),
                )
            }
            QueryIntent.find -> {
                val matches = filtered.take((spec.limit ?: 5).coerceIn(1, 15))
                if (matches.isEmpty()) {
                    return ChatAnswerResult("在 $rangeLabel 没有找到符合条件的消费记录。")
                }
                val lines = matches.joinToString("\n") { e ->
                    val dt = e.occurredLocalDateTime().format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
                    "• $dt ${e.title.ifBlank { e.merchant }} ${Currencies.of(e.currency).format(e.amount)}（${AppCategories.byId(e.categoryId).name}）"
                }
                ChatAnswerResult(
                    replyText = "找到 ${matches.size} 笔相关流水：\n$lines",
                    links = listOf(ChatLink("查看这 ${matches.size} 笔流水", matches.map { it.id })),
                )
            }
            QueryIntent.budget_status, QueryIntent.anomalies -> {
                ChatAnswerResult("已为你整理统计信息。")
            }
            QueryIntent.sum, QueryIntent.fuzzy -> {
                val expenses = filtered.filter { it.type == EntryType.expense }
                if (expenses.isEmpty()) {
                    val foreignNote = Currencies.foreignCurrencyNote(filtered, book.settings)
                    return ChatAnswerResult(
                        replyText = if (foreignNote.isNotBlank()) "$rangeLabel 无人民币支出，$foreignNote" else "在 $rangeLabel 还没有符合条件的支出记录。",
                    )
                }
                val cnySum = expenses.sumOf { Currencies.entryAmountInCny(it, book.settings) ?: 0.0 }
                val foreign = Currencies.foreignCurrencyNote(expenses, book.settings, type = EntryType.expense)
                val targetLabel = buildString {
                    if (spec.merchant != null) append("「${spec.merchant}」")
                    if (spec.categoryId != null) append("「${AppCategories.byId(spec.categoryId).name}」")
                }.ifBlank { "总支出" }

                val factLine = "$rangeLabel $targetLabel 为 ${Currencies.cny.format(cnySum)}，共 ${expenses.size} 笔。" +
                    if (foreign.isNotBlank()) " $foreign" else ""

                val polished = if (allowModelPolish && aiEngine.isReady(book.settings)) {
                    aiEngine.generateOnce(
                        model = aiEngine.activeChatModel(book.settings),
                        systemPrompt = "你是潮汐账本助手。把给定统计事实润色成一句自然友好的中文回复，禁止改动任何数字。",
                        userPrompt = factLine,
                        maxTokens = 100,
                        temperature = 0.2,
                    )?.takeIf { preservesStats(factLine, it) }
                } else null

                ChatAnswerResult(
                    replyText = polished ?: factLine,
                    links = listOf(ChatLink("查看这 ${expenses.size} 笔流水", expenses.map { it.id })),
                )
            }
        }
    }

    private fun filterEntries(spec: LedgerQuerySpec, entries: List<LedgerEntry>): List<LedgerEntry> {
        return entries.filter { e ->
            if (e.type == EntryType.transfer && spec.intent != QueryIntent.find && spec.intent != QueryIntent.latest) {
                return@filter false
            }
            val date = e.occurredLocalDateTime().toLocalDate()
            if (spec.startDate != null && date.isBefore(spec.startDate)) return@filter false
            if (spec.endDate != null && date.isAfter(spec.endDate)) return@filter false
            if (spec.categoryId != null && e.categoryId != spec.categoryId) return@filter false
            if (spec.channel != null && e.channel != spec.channel) return@filter false
            if (spec.amountTarget != null && abs(e.amount - spec.amountTarget) > 0.01) return@filter false
            if (spec.merchant != null) {
                if (!MerchantCanonicalizer.matchesMerchantFilter(e, spec.merchant)) return@filter false
            }
            true
        }.sortedByDescending { it.occurredAt }
    }

    /**
     * 两段式混合检索引擎（对应 docs/03 §7 与 docs/06 向量升级点）：
     * - 第一段：规范化分词（单字/数字整块/中文 bigram/≤4字短词整词）全文召回 + 稠密消费概念向量召回，筛出 Top 24；
     * - 第二段：TF-IDF 稀疏余弦（词形精度） × 稠密概念嵌入向量余弦（跨词语义泛化，如“给猫买的东西→猫粮”、“打车→出行分类”）+ 时间近度重排，输出 Top K。
     */
    fun searchFuzzy(
        query: String,
        book: LedgerBook,
        limit: Int = 5,
        extraTerms: List<String> = emptyList(),
    ): List<LedgerEntry> {
        if (book.entries.isEmpty() || query.isBlank()) return emptyList()
        val matchedClusters = SemanticConceptIndex.matchClusters(query)
        val queryDenseVec = SemanticConceptIndex.embedText(
            (listOf(query) + extraTerms).joinToString(" ")
        )
        val hasQueryDense = queryDenseVec.any { it > 0.0 }

        val expandedText = (listOf(query) + extraTerms + matchedClusters.flatMap { it.allTerms })
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" ")

        val qTokens = tokenize(query)
        val expandedTokens = tokenize(expandedText)
        if (qTokens.isEmpty() && expandedTokens.isEmpty() && !hasQueryDense && extraTerms.isEmpty()) {
            return emptyList()
        }

        val normalizedExtra = extraTerms.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val hasConceptContext = matchedClusters.isNotEmpty() || normalizedExtra.isNotEmpty() || hasQueryDense

        data class DocCandidate(
            val entry: LedgerEntry,
            val tokens: List<String>,
            val tokenSet: Set<String>,
            val lexicalRecall: Double,
            val denseCosine: Double,
            val stage1Score: Double,
        )

        val shortlisted = book.entries.mapNotNull { entry ->
            val conceptTags = SemanticConceptIndex.conceptTagsForEntry(entry)
            val canonicalMerchant = MerchantCanonicalizer.groupKey(entry)
            val docText = listOf(
                entry.title,
                entry.merchant,
                canonicalMerchant,
                entry.counterpartyName,
                entry.note,
                AppCategories.byId(entry.categoryId).name,
                entry.channel.label,
                entry.sourceLabel,
                entry.fundingAccount,
                "%.2f".format(entry.amount),
                conceptTags.joinToString(" "),
                entry.tags.joinToString(" "),
                entry.locationInfo,
            ).joinToString(" ")
            val tokens = tokenize(docText)
            val tokenSet = tokens.toSet()

            val exactHits = qTokens.count { qTok ->
                qTok in tokenSet || (qTok.length == 1 && tokenSet.any { it.contains(qTok) })
            }
            val lexicalRecall = if (qTokens.isNotEmpty() && exactHits > 0) {
                exactHits.toDouble() / (tokenSet.size + 1).coerceAtLeast(2)
            } else 0.0

            val semanticClusterScore = SemanticConceptIndex.semanticMatchScore(entry, matchedClusters)
            val denseCos = if (hasQueryDense) {
                SemanticConceptIndex.denseCosine(queryDenseVec, SemanticConceptIndex.embedEntry(entry))
            } else 0.0
            val extraHits = normalizedExtra.count { term -> entryContainsTerm(entry, term) }

            val stage1 = exactHits * 0.65 + lexicalRecall * 1.4 + semanticClusterScore + denseCos * 1.8 + extraHits * 1.5
            if (exactHits == 0 && semanticClusterScore <= 0.0 && denseCos < 0.35 && extraHits == 0) {
                null
            } else {
                DocCandidate(entry, tokens, tokenSet, lexicalRecall, denseCos, stage1)
            }
        }.sortedByDescending { it.stage1Score }.take(24)

        if (shortlisted.isEmpty()) return emptyList()

        // Stage 2: TF-IDF sparse cosine + Dense Concept Embedding cosine + recency bonus
        val n = shortlisted.size.toDouble()
        val df = HashMap<String, Int>()
        shortlisted.forEach { cand ->
            cand.tokenSet.forEach { t -> df[t] = (df[t] ?: 0) + 1 }
        }
        fun idf(term: String): Double = ln((n + 1.0) / ((df[term] ?: 0) + 1.0)) + 1.0

        val qVecTokens = if (expandedTokens.isNotEmpty()) expandedTokens else qTokens
        val qVec = qVecTokens.groupingBy { it }.eachCount().mapValues { (t, c) -> (1.0 + ln(c.toDouble())) * idf(t) }
        val qNorm = sqrt(qVec.values.sumOf { it * it }).coerceAtLeast(1e-9)
        val today = LocalDate.now()

        val ranked = shortlisted.map { cand ->
            val dVec = cand.tokens.groupingBy { it }.eachCount().mapValues { (t, c) -> (1.0 + ln(c.toDouble())) * idf(t) }
            val dNorm = sqrt(dVec.values.sumOf { it * it }).coerceAtLeast(1e-9)
            val dot = qVec.entries.sumOf { (t, w) -> w * (dVec[t] ?: 0.0) }
            val tfIdfCosine = (dot / (qNorm * dNorm)).coerceIn(0.0, 1.0)

            val daysAgo = ChronoUnit.DAYS.between(cand.entry.occurredLocalDateTime().toLocalDate(), today)
            val recency = when {
                daysAgo in 0..7 -> 0.12
                daysAgo in 8..30 -> 0.06
                else -> 0.0
            }
            val finalScore = cand.stage1Score * 0.45 + tfIdfCosine * 0.6 + cand.denseCosine * 0.85 + recency
            cand.entry to finalScore
        }

        val minScore = if (hasConceptContext) 0.75 else 0.25
        return ranked
            .filter { it.second >= minScore }
            .sortedByDescending { it.second }
            .take(limit)
            .map { it.first }
    }

    private val cjkStopParticles = Regex("""[的了呢吗啊吧呀哦嘛在去给把被和与或]""")
    private val tokenChunkRegex = Regex("""\d+(?:\.\d+)?|[a-z0-9]+|[\p{IsHan}]+""")

    /**
     * 规范化分词（严格对齐 docs/03 §7.1）：
     * - 纯数字块：整块保留（同时保留整数部分，如 39.00 → 39.00, 39）
     * - 英文/数字混合块：整词保留
     * - 中文块：剔除虚词切分后，长度 ≤1 整字保留（支持“猫”“药”“书”单字检索）；长度 ≥2 生成全部相邻两字 bigram，且长度 ≤4 时额外保留整词。
     */
    internal fun tokenize(text: String): List<String> {
        val lower = text.lowercase().trim()
        if (lower.isEmpty()) return emptyList()
        val tokens = mutableListOf<String>()
        for (match in tokenChunkRegex.findAll(lower)) {
            val chunk = match.value
            when {
                chunk[0].isDigit() && chunk.all { it.isDigit() || it == '.' } -> {
                    tokens += chunk
                    val intPart = chunk.substringBefore('.')
                    if (intPart.isNotEmpty() && intPart != chunk) tokens += intPart
                }
                chunk[0] in 'a'..'z' || chunk[0].isDigit() -> {
                    tokens += chunk
                }
                else -> {
                    val subSegments = if (chunk.length > 1) {
                        chunk.split(cjkStopParticles).filter { it.isNotEmpty() }
                    } else {
                        listOf(chunk)
                    }
                    for (seg in subSegments) {
                        if (seg.length == 1) {
                            if (!cjkStopParticles.matches(seg)) tokens += seg
                        } else {
                            for (i in 0 until seg.length - 1) {
                                tokens += seg.substring(i, i + 2)
                            }
                            if (seg.length <= 4) {
                                tokens += seg
                            }
                        }
                    }
                }
            }
        }
        return tokens
    }

    /** Batch classify auto-capture notifications using smallest installed Gemma 4 model */
    suspend fun classifyCapturesBatch(
        captures: List<LedgerCapture>,
        verdicts: List<RuleClassificationVerdict>,
        book: LedgerBook,
    ): List<AiCaptureFields?>? {
        if (captures.isEmpty()) return emptyList()
        val model = aiEngine.captureModelFor(book.settings)
        if (!LlamaJniBridge.nativeLibAvailable || !aiEngine.isInstalled(model)) return null

        val catList = AppCategories.expenseCategories.joinToString("|") { it.name }
        val rows = captures.mapIndexed { idx, cap ->
            val ruleName = AppCategories.byId(verdicts[idx].categoryId).name
            val hist = MerchantCanonicalizer.lookupMerchantCategory(book.merchantCategories, cap.merchant, cap.rawBody)
                ?.let { AppCategories.byId(it).name }
                .orEmpty()
            "$idx|${cap.entryType}|${cap.title}|${cap.merchant}|${cap.counterpartyName}|${cap.itemName}|${cap.source}|$ruleName|$hist|${cap.rawBody.take(100)}"
        }.joinToString("\n")

        val sys = "你是潮汐账本自动记账分类器。${book.settings.aiCaptureSpec}\n" +
            "可选分类：$catList\n" +
            "只输出一行 JSON 对象，键为行号 \"0\",\"1\"...，每个值包含 t(标题),m(商户),p(对方),c(分类中文名),cc(置信度0-1),g(最多2个标签数组),n(简短备注)。"
        val raw = aiEngine.generateOnce(
            model = model,
            systemPrompt = sys,
            userPrompt = rows,
            maxTokens = 360,
            temperature = 0.1,
            noThink = true,
        ) ?: return null

        return parseCaptureBatchJson(raw, captures.size)
    }

    private fun parseCaptureBatchJson(raw: String, count: Int): List<AiCaptureFields?> {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return List(count) { null }
        val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
            ?: return List(count) { null }
        return (0 until count).map { idx ->
            val item = obj.optJSONObject(idx.toString()) ?: return@map null
            val catName = item.optString("c")
            val catId = AppCategories.byNameOrId(catName)?.id
            val tagsArr = item.optJSONArray("g") ?: JSONArray()
            val tags = buildList {
                for (i in 0 until minOf(tagsArr.length(), 3)) {
                    val t = tagsArr.optString(i).trim()
                    if (t.isNotEmpty()) add(t)
                }
            }
            AiCaptureFields(
                title = item.optString("t").takeIf { it.isNotBlank() },
                merchant = item.optString("m").takeIf { it.isNotBlank() },
                counterpartyName = item.optString("p").takeIf { it.isNotBlank() },
                categoryId = catId,
                categoryConfidence = item.optDouble("cc", 0.8),
                tags = tags,
                note = item.optString("n").takeIf { it.isNotBlank() },
            )
        }
    }
}
