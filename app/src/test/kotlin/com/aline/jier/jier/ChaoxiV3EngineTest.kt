package com.aline.jier.jier

import com.aline.jier.jier.ai.AiNotificationBrain
import com.aline.jier.jier.ai.BrainCorrectionSample
import com.aline.jier.jier.ai.BrainDecision
import com.aline.jier.jier.ai.LedgerQueryEngine
import com.aline.jier.jier.ai.LocalAiEngine
import com.aline.jier.jier.ai.LocalAiModel
import com.aline.jier.jier.ai.PendingChatAction
import com.aline.jier.jier.ai.QueryIntent
import com.aline.jier.jier.engine.ClassificationEngine
import com.aline.jier.jier.engine.ExchangeRateService
import com.aline.jier.jier.engine.LedgerStatsEngine
import com.aline.jier.jier.engine.NlpParser
import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.AppI18n
import com.aline.jier.jier.model.AppLanguageOption
import com.aline.jier.jier.model.BudgetEnvelope
import com.aline.jier.jier.model.CategorizationRule
import com.aline.jier.jier.model.Currencies
import com.aline.jier.jier.model.CustomCategory
import com.aline.jier.jier.model.UiLang
import com.aline.jier.jier.model.localizedLabel
import com.aline.jier.jier.model.localizedName
import java.util.Locale
import com.aline.jier.jier.model.EntryType
import com.aline.jier.jier.model.LedgerBook
import com.aline.jier.jier.model.LedgerEntry
import com.aline.jier.jier.model.VaultSettings
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class ChaoxiV3EngineTest {

    @Test
    fun `nlp parser handles chinese numerals colloquial money and known merchants`() {
        val r1 = NlpParser.parse("昨天在星巴克喝拿铁花了三十八块钱")
        assertEquals(38.0, r1.amount ?: 0.0, 0.001)
        assertEquals("星巴克", r1.merchant)
        assertEquals("food", r1.categoryId)
        assertEquals(false, r1.isIncome)

        val r2 = NlpParser.parse("今天发工资8000元")
        assertEquals(8000.0, r2.amount ?: 0.0, 0.001)
        assertEquals(true, r2.isIncome)
        assertEquals("salary", r2.categoryId)

        val r3 = NlpParser.parse("打车3块5")
        assertEquals(3.5, r3.amount ?: 0.0, 0.001)
        assertEquals("mobility", r3.categoryId)
    }

    @Test
    fun `currency catalog keeps foreign currencies separate when rate unset`() {
        val usdEntry = LedgerEntry(amount = 10.0, currency = "USD", type = EntryType.expense)
        val cnyEntry = LedgerEntry(amount = 50.0, currency = "CNY", type = EntryType.expense)
        val noRateSettings = VaultSettings()
        assertNull(Currencies.entryAmountInCny(usdEntry, noRateSettings))
        assertEquals(50.0, Currencies.entryAmountInCny(cnyEntry, noRateSettings) ?: 0.0, 0.001)

        val withRateSettings = VaultSettings(currencyRates = mapOf("USD" to 7.2))
        assertEquals(72.0, Currencies.entryAmountInCny(usdEntry, withRateSettings) ?: 0.0, 0.001)
    }

    @Test
    fun `classification engine runs custom rules and extracts card tail`() {
        val book = LedgerBook(
            customRules = listOf(
                CategorizationRule(keyword = "瑞幸", categoryId = "food", tags = listOf("咖啡"))
            )
        )
        val cap = LedgerCapture(
            id = "c1",
            title = "微信支付",
            merchant = "瑞幸咖啡",
            counterpartyName = "",
            itemName = "生椰拿铁",
            rawBody = "使用招商银行尾号8821消费人民币19.90元",
            scenario = "merchantPayment",
            detailSummary = "",
            amount = 19.9,
            currency = "CNY",
            entryType = "expense",
            channel = "wechatPay",
            source = "wechat",
            capturedAt = Instant.now().toString(),
            postedAtMillis = System.currentTimeMillis(),
            confidence = 0.95,
            defaultCategoryId = "daily",
            profileId = 0,
            mergeKey = "",
            relatedSources = emptyList(),
        )
        val verdict = ClassificationEngine.ruleVerdictForCapture(cap, book)
        assertEquals("food", verdict.categoryId)
        assertEquals("瑞幸", verdict.matchedRuleKeyword)
        assertEquals("招商银行 ••8821", ClassificationEngine.extractFundingAccount(cap.rawBody, cap.source, cap.channel))
    }

    @Test
    fun `stats engine detects duplicate charge and computes hero budget`() {
        val now = Instant.now()
        val e1 = LedgerEntry(
            id = "e1",
            title = "麦当劳",
            merchant = "麦当劳",
            amount = 36.0,
            type = EntryType.expense,
            categoryId = "food",
            occurredAt = now.toString(),
        )
        val e2 = e1.copy(id = "e2", occurredAt = now.minusSeconds(120).toString())
        val book = LedgerBook(
            entries = listOf(e1, e2),
            budgets = listOf(BudgetEnvelope(name = "月度预算", limitAmount = 3000.0, isOverall = true)),
        )
        val anomalies = LedgerStatsEngine.detectAnomalies(book)
        assertTrue(anomalies.isNotEmpty())
        val hero = LedgerStatsEngine.overallHeroBudget(book)
        assertNotNull(hero)
        assertEquals(72.0, hero?.spent ?: 0.0, 0.001)
    }

    @Test
    fun `query engine parses rules and generates inline add draft without LLM`() = runTest {
        val todayNoon = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
        val book = LedgerBook(
            entries = listOf(
                LedgerEntry(id = "1", title = "星巴克", merchant = "星巴克", amount = 38.0, categoryId = "food", occurredAt = todayNoon),
                LedgerEntry(id = "2", title = "滴滴出行", merchant = "滴滴", amount = 22.0, categoryId = "mobility", occurredAt = todayNoon),
            )
        )
        val spec = LedgerQueryEngine(LocalAiEngine(android.app.Application())).parseQueryByRules("这个月餐饮花了多少")
        assertNotNull(spec)
        assertEquals(QueryIntent.sum, spec?.intent)
        assertEquals("food", spec?.categoryId)

        // Note: answerQuestion with write-intent returns PendingChatAction.Add without needing native lib
        val engine = LedgerQueryEngine(LocalAiEngine(android.app.Application()))
        val addRes = engine.answerQuestion("帮我记一笔午饭花了35元", book)
        assertTrue(addRes.pendingAction is PendingChatAction.Add)
        val drafts = (addRes.pendingAction as PendingChatAction.Add).drafts
        assertEquals(1, drafts.size)
        assertEquals(35.0, drafts.first().amount, 0.001)
    }

    @Test
    fun `ai brain canonicalizes merchants retrieves bigram corrections and guards facts`() {
        assertEquals("美团", AiNotificationBrain.canonicalizeMerchant("北京三快在线科技有限公司"))
        assertEquals("拼多多", AiNotificationBrain.canonicalizeMerchant("财付通-拼多多平台商户"))
        assertEquals("饿了么", AiNotificationBrain.canonicalizeMerchant("上海拉扎斯信息科技有限公司"))

        val cap = LedgerCapture(
            id = "cap-brain-1",
            title = "微信支付",
            merchant = "北京三快在线科技有限公司",
            counterpartyName = "",
            itemName = "黄焖鸡米饭",
            rawBody = "使用招商银行尾号8821向北京三快在线科技有限公司付款26.50元",
            scenario = "merchantPayment",
            detailSummary = "",
            amount = 26.50,
            currency = "USD",
            entryType = "expense",
            channel = "wechatPay",
            source = "wechat",
            capturedAt = Instant.now().toString(),
            postedAtMillis = System.currentTimeMillis(),
            confidence = 0.95,
            defaultCategoryId = "daily",
            profileId = 0,
            mergeKey = "",
            relatedSources = emptyList(),
        )
        val samples = listOf(
            BrainCorrectionSample(
                snippet = "北京三快在线 黄焖鸡米饭 午餐",
                merchant = "美团",
                categoryId = "food",
                title = "美团 午餐",
            ),
            BrainCorrectionSample(
                snippet = "中国石油 加油站",
                merchant = "中国石油",
                categoryId = "mobility",
                title = "中石油 加油",
            ),
        )
        val hits = AiNotificationBrain.retrieveCorrectionMemory(cap, samples)
        assertEquals(1, hits.size)
        assertEquals("food", hits.first().categoryId)

        // 4-tier JSON + KV salvage check
        val strict = AiNotificationBrain.parseStrictBatchJson(
            """{"0":{"t":"美团 午餐","m":"美团","c":"餐饮","cc":0.92,"g":["外卖"]}}""",
            1,
        )
        assertEquals("food", strict[0]?.categoryId)
        assertEquals("美团", strict[0]?.merchant)

        val salvaged = AiNotificationBrain.salvageSingleFromText("""{"m":"美团","c":"餐饮""", 0)
        assertEquals("food", salvaged?.categoryId)

        // FACT immutability: amount/currency/fundingAccount remain locked to original capture
        val committed = AiNotificationBrain.commitDecisionToBook(
            book = LedgerBook(),
            decision = BrainDecision(
                capture = cap,
                resolvedTitle = "美团 午餐",
                normalizedMerchant = "美团",
                counterpartyName = "",
                categoryId = "food",
                categoryConfidence = 0.92,
                tags = listOf("微信", "千问整理"),
                note = "午间外卖",
                usedLlm = true,
                fixedRule = false,
                usedCorrectionMemory = true,
                reasoning = "千问语义终审",
                latencyMs = 45L,
            ),
        )
        val saved = committed.entries.first()
        assertEquals(26.50, saved.amount, 0.001)
        assertEquals("USD", saved.currency)
        assertEquals("招商银行 ••8821", saved.fundingAccount)
        assertEquals("美团", saved.merchant)
        assertEquals("food", saved.categoryId)
    }

    @Test
    fun `model downloader validates mirror urls redirects and content ranges`() {
        assertTrue(
            LocalModelDownloadBridge.isAllowedInitialUrl(
                "https://modelscope.cn/models/unsloth/Qwen3-0.6B-GGUF/resolve/master/Qwen3-0.6B-Q4_0.gguf"
            )
        )
        assertTrue(
            LocalModelDownloadBridge.isAllowedInitialUrl(
                "https://huggingface.co/ggml-org/Qwen3-0.6B-GGUF/resolve/main/Qwen3-0.6B-Q4_0.gguf"
            )
        )
        assertEquals(
            false,
            LocalModelDownloadBridge.isAllowedInitialUrl("https://evil.example.com/a.gguf")
        )
        assertEquals(
            false,
            LocalModelDownloadBridge.isAllowedInitialUrl("https://modelscope.cn/models/a/b/resolve/master/readme.md")
        )
        assertEquals(
            "https://cdn-lfs-cn-1.modelscope.cn/prod/lfs-objects/file.gguf",
            LocalModelDownloadBridge.resolveRedirectUrl(
                "https://modelscope.cn/models/a/b/resolve/master/x.gguf",
                "https://cdn-lfs-cn-1.modelscope.cn/prod/lfs-objects/file.gguf",
            )
        )
        assertEquals(
            382156480L,
            LocalModelDownloadBridge.parseContentRangeTotal("bytes 0-3/382156480")
        )
    }

    @Test
    fun `query engine gives distinct ledger-grounded conversational replies without LLM`() = runTest {
        val todayNoon = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
        val book = LedgerBook(
            entries = listOf(
                LedgerEntry(id = "e1", title = "星巴克咖啡", merchant = "星巴克", amount = 38.0, categoryId = "food", occurredAt = todayNoon),
                LedgerEntry(id = "e2", title = "三月工资", merchant = "公司", amount = 8500.0, categoryId = "salary", type = EntryType.income, occurredAt = todayNoon),
            ),
            budgets = listOf(BudgetEnvelope(name = "月度总预算", limitAmount = 3000.0, isOverall = true)),
        )
        val engine = LedgerQueryEngine(LocalAiEngine(android.app.Application()))

        val greet = engine.answerQuestion("你好", book)
        assertTrue(greet.replyText.contains("知账"))
        assertTrue(greet.replyText.contains("38"))

        val advice = engine.answerQuestion("帮我分析一下怎么省钱", book)
        assertTrue(advice.replyText.contains("星巴克"))
        assertTrue(advice.replyText.contains("餐饮"))
        assertTrue(advice.replyText != greet.replyText)

        val income = engine.answerQuestion("这个月收入多少", book)
        assertTrue(income.replyText.contains("8,500") || income.replyText.contains("8500"))
        assertTrue(income.replyText != advice.replyText)
    }

    @Test
    fun `promo ad filter rejects hk alipay and mainland promo notifications while keeping real payments`() {
        // Real ad captured from AlipayHK on device
        val adEvent = NotificationParser.parse(
            packageName = "hk.alipay.wallet",
            profileId = 0,
            title = "🇲🇴 澳門快閃遊！食買玩賺高達 $999",
            body = "週末過大海啱用！完成消費任務邊玩邊賺回贈，最高攞走 $999 💰",
            postedAt = System.currentTimeMillis(),
            sourceOverride = "alipay",
        )
        assertNull(adEvent)
        assertTrue(NotificationPromoFilter.isPromoOrAd("🇲🇴 澳門快閃遊！食買玩賺高達 $999 完成消費任務邊玩邊賺回贈，最高攞走 $999"))
        assertEquals(false, NotificationSourcePolicy.looksLikePayment("最高领88元红包！限时抢购优惠券"))
        assertTrue(NotificationPromoFilter.isPromoOrAd("借呗可借额度20000元，日利率低至0.02%"))

        // Real payments with discount/promo words must still be parsed cleanly
        val realPayWithCoupon = NotificationParser.parse(
            packageName = "com.tencent.mm",
            profileId = 0,
            title = "微信支付",
            body = "微信支付: 已支付¥25.00（优惠立减2元）",
            postedAt = System.currentTimeMillis(),
        )
        assertNotNull(realPayWithCoupon)
        assertEquals(25.0, realPayWithCoupon?.amount ?: 0.0, 0.001)

        val realBankCharge = NotificationParser.parse(
            packageName = "com.icbc",
            profileId = 0,
            title = "工商银行",
            body = "您尾号8821储蓄卡消费人民币58.00元",
            postedAt = System.currentTimeMillis(),
        )
        assertNotNull(realBankCharge)
        assertEquals(58.0, realBankCharge?.amount ?: 0.0, 0.001)

        // LLM tx=false schema parsing check
        val blockedBatch = AiNotificationBrain.parseStrictBatchJson(
            """{"0":{"tx":false,"t":"广告","m":"AlipayHK","c":"日常","cc":0.99}}""",
            1,
        )
        assertEquals(false, blockedBatch[0]?.isRealTransaction)
    }

    @Test
    fun `query engine answers yesterday and unknown check queries without hallucination`() = runTest {
        val todayNoon = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
        val yestNoon = LocalDate.now().minusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toString()
        val book = LedgerBook(
            entries = listOf(
                LedgerEntry(id = "t1", title = "瑞幸咖啡", merchant = "瑞幸咖啡", amount = 19.9, categoryId = "food", occurredAt = todayNoon),
                LedgerEntry(id = "y1", title = "麦当劳", merchant = "麦当劳", amount = 32.0, categoryId = "food", occurredAt = yestNoon),
            )
        )
        val engine = LedgerQueryEngine(LocalAiEngine(android.app.Application()))

        val typoCheck = engine.answerQuestion("粘贴有消费吗", book)
        assertTrue(typoCheck.replyText.contains("没有找到与「粘贴」相关的消费记录"))
        assertTrue(typoCheck.replyText.contains("昨天"))
        assertTrue(typoCheck.replyText.contains("32"))

        val yestCheck = engine.answerQuestion("昨天有消费吗", book)
        assertTrue(yestCheck.replyText.contains("麦当劳"))
        assertTrue(yestCheck.replyText.contains("32"))

        // AI Brain Stage A plan parser check (typo recovery + add intent extraction)
        val fixedToday = LocalDate.of(2026, 12, 1)
        val typoPlan = LedgerQueryEngine.parseBrainPlanJson(
            """{"mode":"query","corrected":"昨天有消费吗","intent":"find","days_ago":1,"merchant":null,"category":null}""",
            today = fixedToday,
        )
        assertNotNull(typoPlan)
        assertEquals("昨天有消费吗", typoPlan?.correctedQuestion)
        assertEquals(fixedToday.minusDays(1), typoPlan?.spec?.startDate)
        assertEquals(QueryIntent.find, typoPlan?.spec?.intent)

        val addPlan = LedgerQueryEngine.parseBrainPlanJson(
            """{"mode":"add","corrected":"午饭瑞幸19.9","amount":19.9,"merchant":"瑞幸咖啡","title":"瑞幸 拿铁","category":"餐饮","type":"expense"}""",
            today = fixedToday,
        )
        assertEquals("add", addPlan?.mode)
        assertEquals(19.9, addPlan?.addAmount ?: 0.0, 0.001)
        assertEquals("food", addPlan?.addCategoryId)
    }

    @Test
    fun `bochk and hk wallet notifications parse accurately and filter hk promos`() {
        val now = 1_733_040_000_000L

        val bochkSpend = NotificationParser.parse(
            packageName = "com.bochk.app.aos",
            profileId = 0,
            title = "中銀香港",
            body = "您的信用卡(尾號1234)於香港麥當勞消費HKD 58.00。",
            postedAt = now,
        )
        assertNotNull(bochkSpend)
        assertEquals("bank", bochkSpend?.source)
        assertEquals(58.0, bochkSpend?.amount ?: 0.0, 0.001)
        assertEquals("HKD", bochkSpend?.currency)
        assertEquals("expense", bochkSpend?.entryType)
        assertEquals("food", bochkSpend?.defaultCategoryId)

        val bochkEnglish = NotificationParser.parse(
            packageName = "com.bochk.app.aos",
            profileId = 0,
            title = "BOCHK Txn Alert",
            body = "Card ending 5678 spent HKD 88.00 at WECHAT*STARBUCKS.",
            postedAt = now,
        )
        assertNotNull(bochkEnglish)
        assertEquals("bank", bochkEnglish?.source)
        assertEquals(88.0, bochkEnglish?.amount ?: 0.0, 0.001)
        assertEquals("HKD", bochkEnglish?.currency)

        val bocPay = NotificationParser.parse(
            packageName = "com.bochk.bocpay",
            profileId = 0,
            title = "BoC Pay",
            body = "已透過BoC Pay付款HK$42.00予大家樂。",
            postedAt = now,
        )
        assertNotNull(bocPay)
        assertEquals("wallet", bocPay?.source)
        assertEquals(42.0, bocPay?.amount ?: 0.0, 0.001)
        assertEquals("HKD", bocPay?.currency)

        val hkPromo = NotificationParser.parse(
            packageName = "com.bochk.app.aos",
            profileId = 0,
            title = "中銀信用卡禮遇",
            body = "迎新優惠！簽賬獎賞賺高達 HK\$1,200 現金回贈，立即登記！",
            postedAt = now,
        )
        assertNull(hkPromo)
    }

    @Test
    fun `bochk and wechat notifications deduplicate across CaptureLinking and ClassificationEngine`() {
        val t0 = 1_733_040_000_000L
        val wechatEvent = NotificationParser.parse(
            packageName = "com.tencent.mm",
            profileId = 0,
            title = "微信支付",
            body = "微信支付：已向香港麥當勞付款HK$58.00",
            postedAt = t0,
        )!!
        val bochkEvent = NotificationParser.parse(
            packageName = "com.bochk.app.aos",
            profileId = 0,
            title = "中銀香港",
            body = "您信用卡(尾號1234)於 WECHAT PAY 消費HKD 58.00。",
            postedAt = t0 + 90_000L, // 90 seconds later
        )!!

        // Layer 1: CaptureLinking matches and merges without clobbering merchant
        val wechatCapture = CaptureLinking.createCapture(wechatEvent)
        assertTrue(CaptureLinking.matchesCapture(wechatCapture, bochkEvent))
        val linkedCapture = CaptureLinking.mergeCapture(wechatCapture, bochkEvent)
        assertEquals("wechat", linkedCapture.source)
        assertEquals("HKD", linkedCapture.currency)
        assertTrue("bank" in linkedCapture.relatedSources)

        // Layer 2: Even if WeChat entered LedgerBook first, subsequent BOCHK merges into the same entry
        val wechatOnlyVerdict = ClassificationEngine.ruleVerdictForCapture(wechatCapture, LedgerBook())
        var book = ClassificationEngine.applyCaptureToBook(
            book = LedgerBook(),
            capture = wechatCapture,
            aiFields = null,
            ruleVerdict = wechatOnlyVerdict,
            usedTemplate = false,
            usedCache = false,
        )
        assertEquals(1, book.entries.size)

        val bochkCapture = CaptureLinking.createCapture(bochkEvent)
        val bochkVerdict = ClassificationEngine.ruleVerdictForCapture(bochkCapture, book)
        book = ClassificationEngine.applyCaptureToBook(
            book = book,
            capture = bochkCapture,
            aiFields = null,
            ruleVerdict = bochkVerdict,
            usedTemplate = false,
            usedCache = false,
        )
        assertEquals(1, book.entries.size)
        val mergedEntry = book.entries.single()
        assertEquals("food", mergedEntry.categoryId)
        assertTrue(
            "expected merchant to contain 麥當勞, got merchant='${mergedEntry.merchant}', wechatCp='${wechatEvent.counterpartyName}', wechatM='${wechatEvent.merchant}', bochkM='${bochkEvent.merchant}'",
            mergedEntry.merchant.contains("麥當勞"),
        )
        assertEquals("中银香港 ••1234", mergedEntry.fundingAccount)
        assertEquals("HKD", mergedEntry.currency)

        // Negative guard: same amount but different currency (CNY vs HKD) must NOT falsely merge
        val cnyWechatEvent = NotificationParser.parse(
            packageName = "com.tencent.mm",
            profileId = 0,
            title = "微信支付",
            body = "微信支付：已向星巴克付款58.00元",
            postedAt = t0 + 10_000L,
        )!!
        val cnyCapture = CaptureLinking.createCapture(cnyWechatEvent)
        assertFalse(CaptureLinking.matchesCapture(cnyCapture, bochkEvent))
        val cnyVerdict = ClassificationEngine.ruleVerdictForCapture(cnyCapture, book)
        val bookWithBoth = ClassificationEngine.applyCaptureToBook(
            book = book,
            capture = cnyCapture,
            aiFields = null,
            ruleVerdict = cnyVerdict,
            usedTemplate = false,
            usedCache = false,
        )
        assertEquals(2, bookWithBoth.entries.size)
    }

    @Test
    fun `semantic concept reasoning connects burgers coffee transit medicine and delivery to real merchants`() = runTest {
        val recentIso = LocalDate.now().minusDays(2).atTime(12, 30).atZone(ZoneId.systemDefault()).toInstant().toString()
        val book = LedgerBook(
            entries = listOf(
                LedgerEntry(id = "m1", title = "微信支付", merchant = "麦当劳", amount = 38.5, categoryId = "food", occurredAt = recentIso),
                LedgerEntry(id = "c1", title = "微信支付", merchant = "瑞幸咖啡", amount = 16.0, categoryId = "food", occurredAt = recentIso),
                LedgerEntry(id = "t1", title = "八达通", merchant = "港鐵 MTR", amount = 12.5, currency = "HKD", categoryId = "mobility", occurredAt = recentIso),
                LedgerEntry(id = "h1", title = "BoC Pay+", merchant = "万宁", amount = 89.0, currency = "HKD", categoryId = "health", occurredAt = recentIso),
                LedgerEntry(id = "e1", title = "支付宝", merchant = "顺丰速运", amount = 18.0, categoryId = "daily", occurredAt = recentIso),
            ),
        )
        val engine = LedgerQueryEngine(LocalAiEngine(android.app.Application()))

        val burgerAns = engine.answerQuestion("最近是不是有吃关于汉堡的店", book)
        assertTrue("Expected McDonald's in burger answer, got: ${burgerAns.replyText}", burgerAns.replyText.contains("麦当劳"))
        assertFalse("Should not confuse Starbucks/Luckin with burgers", burgerAns.replyText.contains("瑞幸"))

        val coffeeAns = engine.answerQuestion("最近有没有喝咖啡", book)
        assertTrue("Expected Luckin in coffee answer, got: ${coffeeAns.replyText}", coffeeAns.replyText.contains("瑞幸咖啡"))

        val transitAns = engine.answerQuestion("最近有没有坐地铁", book)
        assertTrue("Expected MTR in transit answer, got: ${transitAns.replyText}", transitAns.replyText.contains("MTR"))

        val medAns = engine.answerQuestion("我最近买药了吗", book)
        assertTrue("Expected Mannings in medicine answer, got: ${medAns.replyText}", medAns.replyText.contains("万宁"))

        val expressAns = engine.answerQuestion("最近寄快递了吗", book)
        assertTrue("Expected SF Express in delivery answer, got: ${expressAns.replyText}", expressAns.replyText.contains("顺丰"))

        // Negative case: sushi not in ledger -> must NOT hallucinate McDonald's
        val sushiAns = engine.answerQuestion("最近是不是有吃关于日料寿司的店", book)
        assertFalse(sushiAns.replyText.contains("麦当劳"))

        // Stage A AI plan JSON with related_terms and reasoning
        val plan = LedgerQueryEngine.parseBrainPlanJson(
            """{"mode":"query","corrected":"最近是不是吃过汉堡","intent":"find","days_ago":7,"merchant":"汉堡","category":"餐饮","related_terms":["麦当劳","肯德基"],"reasoning":"汉堡快餐店通常包括麦当劳和肯德基"}""",
            today = LocalDate.of(2026, 12, 1),
        )
        assertNotNull(plan)
        assertEquals(listOf("麦当劳", "肯德基"), plan?.relatedTerms)
        assertTrue(plan?.reasoning?.contains("麦当劳") == true)
    }

    @Test
    fun `ai brain synthesizes taobao multi-message cleanser order with wechat deduction`() {
        val t0 = 1_733_050_000_000L
        val wechatPay = NotificationParser.parse(
            packageName = "com.tencent.mm",
            profileId = 0,
            title = "微信支付",
            body = "微信支付收款59.00元",
            postedAt = t0,
        )!!
        val taobaoOrder = NotificationParser.parse(
            packageName = "com.taobao.taobao",
            profileId = 0,
            title = "淘宝",
            body = "你购买的【至本舒颜修护洗面奶】商家已接单，店铺：至本官方旗舰店",
            postedAt = t0 + 15_000L,
        )
        assertNotNull(taobaoOrder)
        assertEquals("至本舒颜修护洗面奶", taobaoOrder?.itemName)
        assertEquals("至本官方旗舰店", taobaoOrder?.merchant)

        val capture0 = CaptureLinking.createCapture(wechatPay)
        assertTrue(CaptureLinking.matchesCapture(capture0, taobaoOrder!!))
        val mergedCapture = CaptureLinking.mergeCapture(capture0, taobaoOrder)
        assertEquals("wechat", mergedCapture.source)
        assertTrue("taobao" in mergedCapture.relatedSources)
        assertEquals("至本舒颜修护洗面奶", mergedCapture.itemName)
        assertTrue(mergedCapture.title.contains("淘宝") && mergedCapture.title.contains("洗面奶"))

        // Multi-message companion raw synthesis inside AiNotificationBrain
        val rawMsgs = listOf(
            RawNotification("r1", "com.taobao.taobao", "淘宝", "淘宝订单", "你购买的【至本舒颜修护洗面奶】商家已接单", 0, t0 + 10_000L, t0 + 10_000L, "parsed", ""),
            RawNotification("r2", "com.taobao.taobao", "淘宝", "物流提示", "店铺：至本官方旗舰店 您拍下的商品已安排发货", 0, t0 + 25_000L, t0 + 25_000L, "parsed", ""),
        )
        val companion = AiNotificationBrain.synthesizeCompanionContext(capture0, rawMsgs)
        assertEquals("淘宝", companion.platform)
        assertEquals("至本舒颜修护洗面奶", companion.itemName)
        assertEquals("至本官方旗舰店", companion.shopName)
        assertEquals(2, companion.companionCount)

        // Verify Qwen3 multi-notification JSON synthesis fields (pf + i + m + t + n)
        val aiParsed = AiNotificationBrain.parseStrictBatchJson(
            """{"0":{"tx":true,"t":"淘宝 · 至本洗面奶","pf":"淘宝","m":"至本官方旗舰店","i":"至本舒颜修护洗面奶","c":"日常消费","cc":0.95,"g":["淘宝","护肤"],"n":"在淘宝至本官方旗舰店购买至本舒颜修护洗面奶，微信支付59元"}}""",
            count = 1,
        ).single()
        assertNotNull(aiParsed)
        assertEquals("淘宝", aiParsed?.platform)
        assertEquals("至本舒颜修护洗面奶", aiParsed?.itemName)

        val decision = BrainDecision(
            capture = mergedCapture,
            resolvedTitle = aiParsed!!.title!!,
            normalizedMerchant = aiParsed.merchant!!,
            counterpartyName = "",
            categoryId = aiParsed.categoryId!!,
            categoryConfidence = aiParsed.categoryConfidence,
            tags = listOf("微信支付", "淘宝", "跨通知联想"),
            note = aiParsed.note!!,
            usedLlm = true,
            fixedRule = false,
            usedCorrectionMemory = false,
            reasoning = "千问语义终审 · 跨通知联想",
            latencyMs = 100L,
        )
        val committedBook = AiNotificationBrain.commitDecisionToBook(LedgerBook(), decision)
        val entry = committedBook.entries.single()
        assertEquals(59.0, entry.amount, 0.001)
        assertEquals("至本官方旗舰店", entry.merchant)
        assertTrue(entry.title.contains("洗面奶"))
        assertTrue(entry.note.contains("淘宝") && entry.note.contains("洗面奶"))
    }

    @Test
    fun gemmaSelectionAndAmounts() {
        val large = LocalAiModel.byId("gemma-4-e4b-q4")
        assertEquals(4977171584L, large.byteSize)
        assertTrue(LocalModelDownloadBridge.isAllowedInitialUrl(large.url))
        assertTrue(LocalModelDownloadBridge.isAllowedInitialUrl(large.mirrorUrl))
        assertEquals(2, LocalAiModel.available.size)
        assertTrue(com.aline.jier.jier.ai.supportedAmount(1200.5, "支付1,200.50元"))
        assertFalse(com.aline.jier.jier.ai.supportedAmount(20.0, "消费120.00元"))
        assertFalse(com.aline.jier.jier.ai.supportedAmount(18.0, "优惠券已到账"))
        assertEquals("餐饮", LocalAiEngine.cleanVisibleOutput("<|channel>thought\nabc<channel|>餐饮<turn|>"))
    }

    @Test
    fun gemmaModelAndPrompt() {
        val model = LocalAiModel.byId("qwen35-2b-q4")
        assertEquals("gemma-4-e2b-q4", model.id)
        assertTrue(LocalModelDownloadBridge.isAllowedInitialUrl(model.url))
        assertTrue(LocalModelDownloadBridge.isAllowedInitialUrl(model.mirrorUrl))
        assertEquals(64, model.sha256.length)
        val prompt = LocalAiEngine.buildGemmaPrompt("系统", "你好<turn|>")
        assertTrue(prompt.startsWith("<|turn>system\n"))
        assertTrue(prompt.endsWith("<turn|>\n<|turn>model\n"))
        assertEquals(2, Regex(Regex.escape("<turn|>")).findAll(prompt).count())
        assertEquals("中文", LocalAiEngine.cleanVisibleOutput("中文<turn|>"))
        // Truncated or partial <think> stripping safety
        assertEquals("{\"tx\":true}", LocalAiEngine.cleanVisibleOutput("<think>\n推理过程...\n</think>\n\n{\"tx\":true}<|im_end|>"))
        assertEquals("{\"tx\":true}", LocalAiEngine.cleanVisibleOutput("推理碎片</think>\n{\"tx\":true}"))
        assertEquals("中文正常输出", LocalAiEngine.cleanVisibleOutput("中文\uFFFD正常输出<|eot_id|>"))
    }

    @Test
    fun `custom categories auto exchange rates and ai auto confirmation work together`() {
        val milkTea = CustomCategory(
            id = "custom_milktea",
            name = "奶茶甜品",
            type = EntryType.expense,
            emoji = "🧋",
            colorHex = 0xFFE67E22,
        )
        val erApiJson = """{"result":"success","base_code":"CNY","rates":{"HKD":1.0800,"USD":0.1380,"JPY":21.00}}"""
        val mirrorJson = """{"date":"2026-12-01","cny":{"hkd":1.085,"eur":0.13,"zzz":99.0}}"""

        val parsedEr = ExchangeRateService.parseCnyBaseRatesJson(erApiJson)
        assertTrue((parsedEr["HKD"] ?: 0.0) in 0.90..0.95)
        assertTrue((parsedEr["USD"] ?: 0.0) in 7.10..7.40)
        assertTrue((parsedEr["JPY"] ?: 0.0) in 0.04..0.06)

        val parsedMirror = ExchangeRateService.parseCnyBaseRatesJson(mirrorJson)
        assertTrue((parsedMirror["HKD"] ?: 0.0) in 0.90..0.95)
        assertTrue((parsedMirror["EUR"] ?: 0.0) in 7.40..7.90)
        assertFalse(parsedMirror.containsKey("ZZZ"))

        val settings = VaultSettings(
            autoCurrencyRates = parsedEr,
            currencyRates = mapOf("HKD" to 0.95), // manual override takes priority
            customCategories = listOf(milkTea),
        )
        assertEquals(0.95, Currencies.rateToCny(settings, "HKD") ?: 0.0, 0.0001)
        assertEquals(parsedEr["USD"]!!, Currencies.rateToCny(settings, "USD") ?: 0.0, 0.0001)

        AppCategories.syncCustomCategories(settings.customCategories)
        assertEquals("奶茶甜品", AppCategories.byId("custom_milktea", settings).name)
        assertEquals("custom_milktea", AppCategories.byNameOrId("奶茶", settings = settings)?.id)

        val book = LedgerBook(settings = settings)
        val cap = LedgerCapture(
            id = "auto_cap_1",
            title = "微信支付 18.00",
            merchant = "不知名街角小店",
            counterpartyName = "",
            itemName = "",
            rawBody = "微信支付 向不知名街角小店付款¥18.00",
            scenario = "merchantPayment",
            detailSummary = "",
            amount = 18.0,
            currency = "CNY",
            entryType = "expense",
            channel = "wechatPay",
            source = "wechat",
            capturedAt = Instant.now().toString(),
            postedAtMillis = System.currentTimeMillis(),
            confidence = 0.55,
            defaultCategoryId = "daily",
            profileId = 0,
            mergeKey = "",
            relatedSources = emptyList(),
        )
        val verdict = ClassificationEngine.ruleVerdictForCapture(cap, book)
        val updated = ClassificationEngine.applyCaptureToBook(
            book = book,
            capture = cap,
            aiFields = null,
            ruleVerdict = verdict,
            usedTemplate = false,
            usedCache = false,
        )
        // AI/engine auto-confirms without nagging needsReview = true
        assertFalse(updated.entries.first().needsReview)
    }

    @Test
    fun `i18n resolves system zh en ja locales and localized category type labels`() {
        assertEquals(UiLang.EN, AppI18n.resolve(AppLanguageOption.system, Locale.US))
        assertEquals(UiLang.JA, AppI18n.resolve(AppLanguageOption.system, Locale.JAPAN))
        assertEquals(UiLang.ZH, AppI18n.resolve(AppLanguageOption.system, Locale.CHINA))

        AppI18n.sync(AppLanguageOption.en, Locale.CHINA)
        assertEquals("Food", AppCategories.byId("food").localizedName())
        assertEquals("Expense", EntryType.expense.localizedLabel())

        AppI18n.sync(AppLanguageOption.ja, Locale.US)
        assertEquals("食費", AppCategories.byId("food").localizedName())
        assertEquals("収入", EntryType.income.localizedLabel())

        // Reset to zh default cleanly
        AppI18n.sync(AppLanguageOption.zh, Locale.CHINA)
        assertEquals("餐饮", AppCategories.byId("food").localizedName())
    }
}
