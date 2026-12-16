package com.aline.jier.jier.model

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID

@Serializable
enum class EntryType(val label: String) {
    expense("支出"),
    income("收入"),
    transfer("转账"),
}

@Serializable
enum class ExpenseMood(val label: String, val emoji: String) {
    none("无心情", "😐"),
    angry("冲动解压", "😡"),
    happy("开心庆祝", "🎉"),
    tired("疲惫犒劳", "☕"),
    sad("emo抚慰", "🌧️"),
    chill("平静松弛", "🧘"),
}

@Serializable
enum class PaymentChannel(val label: String) {
    cash("现金"),
    bankCard("银行卡"),
    wechatPay("微信支付"),
    alipay("支付宝"),
    googlePay("Google Pay"),
    wallet("数字钱包"),
    savings("储蓄账户"),
    other("其他渠道"),
}

@Serializable
enum class CaptureSource(val label: String) {
    wechat("微信"),
    alipay("支付宝"),
    googlePay("Google Pay"),
    taobao("淘宝"),
    jd("京东"),
    pinduoduo("拼多多"),
    xianyu("闲鱼"),
    bank("银行"),
    wallet("数字钱包"),
    otherPay("其他应用"),
    unknown("未知来源"),
}

@Serializable
enum class LocationTrackingMode(val label: String, val description: String) {
    off("关闭", "不获取也不记录消费位置"),
    foregroundLazy("前台按需", "记账时优先使用近期缓存位置，省电隐私"),
    backgroundPrecise("精准定位", "每次记账刷新 GPS / 网络坐标并匹配常用地点"),
    ipRough("粗略城市", "仅通过 IP 获取城市级位置，不申请定位权限"),
}

@Serializable
enum class ThemeModeOption(val label: String) {
    system("跟随系统"),
    light("浅色模式"),
    dark("深色模式"),
}

@Serializable
enum class ThemePaletteOption(val label: String, val seedHex: Long) {
    tidal("潮汐海蓝", 0xFF1565C0),
    greenApple("青柠森绿", 0xFF1B7A4B),
    lavender("暮光薰衣草", 0xFF6B53A8),
    catppuccin("猫薄荷蓝", 0xFF3E6899),
    tokyoNight("东京夜靛", 0xFF4F5D95),
    strawberry("珊瑚草莓", 0xFFB83B5E),
    midnight("午夜深紫", 0xFF5D468E),
    monochrome("极简黑白", 0xFF3A3A3C),
}

enum class LifePillar(val label: String) {
    essential("日常刚需"),
    growth("成长提升"),
    family("家庭与人"),
    lifestyle("生活弹性"),
    income("收入流"),
    transfer("资金划转"),
}

data class AppCategory(
    val id: String,
    val name: String,
    val type: EntryType,
    val pillar: LifePillar,
    val colorHex: Long,
    val emoji: String,
)

@Serializable
data class CustomCategory(
    val id: String = "custom_" + UUID.randomUUID().toString().take(8),
    val name: String,
    val type: EntryType = EntryType.expense,
    val emoji: String = "🏷️",
    val colorHex: Long = 0xFF00897B,
) {
    fun toAppCategory(): AppCategory = AppCategory(
        id = id,
        name = name.trim(),
        type = type,
        pillar = if (type == EntryType.income) LifePillar.income else LifePillar.lifestyle,
        colorHex = colorHex,
        emoji = emoji.trim().ifBlank { "🏷️" },
    )
}

object AppCategories {
    val builtin: List<AppCategory> = listOf(
        // Expense (13)
        AppCategory("daily", "日常消费", EntryType.expense, LifePillar.essential, 0xFF4A78D0, "🛍️"),
        AppCategory("food", "餐饮", EntryType.expense, LifePillar.essential, 0xFFE67E22, "🍜"),
        AppCategory("housing", "住房", EntryType.expense, LifePillar.essential, 0xFF5C6BC0, "🏠"),
        AppCategory("mobility", "出行", EntryType.expense, LifePillar.essential, 0xFF00897B, "🚕"),
        AppCategory("shopping", "购物", EntryType.expense, LifePillar.lifestyle, 0xFFD81B60, "🛒"),
        AppCategory("health", "健康", EntryType.expense, LifePillar.essential, 0xFF2E7D32, "🩺"),
        AppCategory("education", "学习", EntryType.expense, LifePillar.growth, 0xFF1E88E5, "📚"),
        AppCategory("family", "家庭", EntryType.expense, LifePillar.family, 0xFF8D6E63, "🏡"),
        AppCategory("pets", "宠物", EntryType.expense, LifePillar.family, 0xFFFB8C00, "🐾"),
        AppCategory("travel", "旅行", EntryType.expense, LifePillar.lifestyle, 0xFF00ACC1, "✈️"),
        AppCategory("entertainment", "娱乐", EntryType.expense, LifePillar.lifestyle, 0xFF8E24AA, "🎬"),
        AppCategory("digital", "数码服务", EntryType.expense, LifePillar.growth, 0xFF3949AB, "💻"),
        AppCategory("fitness", "运动", EntryType.expense, LifePillar.growth, 0xFF43A047, "🏃"),
        // Income (4)
        AppCategory("salary", "工资", EntryType.income, LifePillar.income, 0xFF006E61, "💼"),
        AppCategory("bonus", "奖金", EntryType.income, LifePillar.income, 0xFF2E7D32, "🎁"),
        AppCategory("freelance", "副业", EntryType.income, LifePillar.income, 0xFF00838F, "⚡"),
        AppCategory("investment", "投资", EntryType.income, LifePillar.income, 0xFF37474F, "📈"),
        // Transfer (1)
        AppCategory("transfer", "转账", EntryType.transfer, LifePillar.transfer, 0xFF303F9F, "🔁"),
    )

    @Volatile
    private var activeCustom: List<AppCategory> = emptyList()

    fun syncCustomCategories(custom: List<CustomCategory>) {
        activeCustom = custom.filter { it.name.isNotBlank() }.map { it.toAppCategory() }
    }

    val all: List<AppCategory>
        get() = builtin + activeCustom

    val expenseCategories: List<AppCategory>
        get() = all.filter { it.type == EntryType.expense }

    val incomeCategories: List<AppCategory>
        get() = all.filter { it.type == EntryType.income }

    fun allWith(settings: VaultSettings?): List<AppCategory> =
        if (settings == null) all else (builtin + settings.customCategories.filter { it.name.isNotBlank() }.map { it.toAppCategory() })

    fun expenseCategories(settings: VaultSettings?): List<AppCategory> =
        allWith(settings).filter { it.type == EntryType.expense }

    fun incomeCategories(settings: VaultSettings?): List<AppCategory> =
        allWith(settings).filter { it.type == EntryType.income }

    fun byId(id: String?, settings: VaultSettings? = null): AppCategory {
        val list = allWith(settings)
        return list.firstOrNull { it.id == id } ?: list.first()
    }

    fun byNameOrId(raw: String?, fallbackType: EntryType = EntryType.expense, settings: VaultSettings? = null): AppCategory? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val list = allWith(settings)
        list.firstOrNull { it.id.equals(text, ignoreCase = true) || it.name == text }?.let { return it }
        return list.firstOrNull {
            it.type == fallbackType && (it.name.contains(text) || text.contains(it.name))
        }
    }
}

const val NEEDS_REVIEW_TAG = "待确认"
const val AI_TAG = "Gemma整理"
const val AI_FIXED_RULE_TAG = "AI纠错"
const val RULE_TAG = "规则分类"
const val DEFAULT_AI_CAPTURE_SPEC =
    "标题写成“商家 + 用途”（例如“麦当劳 午餐”）；商户写品牌名，不要写“未识别商户”；分类从给定列表里选最贴近的；标签最多 2 个短词。"

@Serializable
data class LedgerEntry(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val merchant: String = "",
    val counterpartyName: String = "",
    val note: String = "",
    val amount: Double = 0.0,
    val currency: String = "CNY",
    val type: EntryType = EntryType.expense,
    val categoryId: String = "daily",
    val channel: PaymentChannel = PaymentChannel.other,
    val occurredAt: String = Instant.now().toString(),
    val tags: List<String> = emptyList(),
    val linkedRefundEntryIds: List<String> = emptyList(),
    val refundedAmount: Double = 0.0,
    val locationInfo: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val mood: ExpenseMood = ExpenseMood.none,
    val autoCaptured: Boolean = false,
    val sourceLabel: String = "",
    val fundingAccount: String = "",
    val inferredFields: Set<String> = emptySet(),
    val autoMergeKey: String = "",
    val autoProfileId: Int = -1,
    val autoPostedAtMillis: Long = 0L,
    val manualOverrideFields: List<String> = emptyList(),
) {
    fun occurredLocalDateTime(): LocalDateTime = parseIsoLocal(occurredAt)

    /** 扣除已绑定退款后的真实净额（原始 amount 作为通知事实永不覆写） */
    val netAmount: Double
        get() = if (type == EntryType.expense) (amount - refundedAmount).coerceAtLeast(0.0) else amount

    val isLinkedRefund: Boolean
        get() = type == EntryType.income && linkedRefundEntryIds.isNotEmpty()

    val isFullyRefunded: Boolean
        get() = type == EntryType.expense && refundedAmount > 0.0 && netAmount < 0.005

    val needsReview: Boolean
        get() = NEEDS_REVIEW_TAG in tags

    val isAiTagged: Boolean
        get() = AI_TAG in tags || "千问整理" in tags || AI_FIXED_RULE_TAG in tags
}

@Serializable
data class LedgerPeriod(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val startAt: String = Instant.now().toString(),
    val endAt: String = Instant.now().toString(),
    val note: String = "",
)

@Serializable
data class BudgetEnvelope(
    val id: String = UUID.randomUUID().toString(),
    val categoryId: String = "daily",
    val name: String = "",
    val limitAmount: Double = 0.0,
    val isOverall: Boolean = false,
)

@Serializable
data class SavingsGoal(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val targetAmount: Double = 0.0,
    val currentAmount: Double = 0.0,
    val targetDate: String? = null,
    val note: String = "",
)

@Serializable
data class RecurringPlan(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val categoryId: String = "digital",
    val amount: Double = 0.0,
    val currency: String = "CNY",
    val billingDay: Int = 1,
    val cycleMonths: Int = 1,
    val active: Boolean = true,
)

@Serializable
data class AssetAccount(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val channel: PaymentChannel = PaymentChannel.bankCard,
    val initialBalance: Double = 0.0,
    val note: String = "",
)

@Serializable
data class CategorizationRule(
    val id: String = UUID.randomUUID().toString(),
    val keyword: String = "",
    val categoryId: String = "daily",
    val tags: List<String> = emptyList(),
    val enabled: Boolean = true,
)

@Serializable
data class FavoriteLocation(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val address: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val categoryId: String = "daily",
    val defaultTitle: String = "",
    val defaultAmount: Double? = null,
)

@Serializable
data class CaptureTemplate(
    val categoryId: String = "daily",
    val hits: Int = 0,
    val misses: Int = 0,
) {
    val trusted: Boolean get() = misses == 0 && hits >= 3
}

@Serializable
data class ChatLink(
    val label: String,
    val entryIds: List<String> = emptyList(),
    val targetTab: String? = null,
)

@Serializable
data class LedgerAiMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String = "assistant",
    val text: String = "",
    val createdAt: String = Instant.now().toString(),
    val links: List<ChatLink> = emptyList(),
    val usedRuleFastPath: Boolean = false,
    val brainNote: String = "",
)

@Serializable
data class VaultSettings(
    val confidentialModeEnabled: Boolean = true,
    val maskAmounts: Boolean = true,
    val quickLockOnBackground: Boolean = true,
    val allowScreenshots: Boolean = false,
    val biometricUnlockEnabled: Boolean = false,
    val autoCaptureEnabled: Boolean = true,
    val defaultExpenseCategoryId: String = "daily",
    val wechatEnabled: Boolean = true,
    val alipayEnabled: Boolean = true,
    val googlePayEnabled: Boolean = true,
    val taobaoEnabled: Boolean = true,
    val jdEnabled: Boolean = true,
    val pinduoduoEnabled: Boolean = true,
    val xianyuEnabled: Boolean = true,
    val bankEnabled: Boolean = true,
    val walletEnabled: Boolean = true,
    val otherPayEnabled: Boolean = true,
    val currencyRates: Map<String, Double> = emptyMap(),
    val autoCurrencyRates: Map<String, Double> = emptyMap(),
    val autoRatesUpdatedAtMillis: Long = 0L,
    val autoUpdateExchangeRates: Boolean = true,
    val autoRatesProvider: String = "",
    val customCategories: List<CustomCategory> = emptyList(),
    val aiCaptureSpec: String = DEFAULT_AI_CAPTURE_SPEC,
    val voiceInputEnabled: Boolean = true,
    val locationMode: LocationTrackingMode = LocationTrackingMode.foregroundLazy,
    val autoRecordLocation: Boolean = false,
    val localAiModelId: String = "gemma-4-e2b-q4",
    val autoAiCaptureEnabled: Boolean = true,
    // v3.0 UI & PennyWise-inspired personalization
    val userName: String = "知账用户",
    val themeMode: ThemeModeOption = ThemeModeOption.system,
    val themePalette: ThemePaletteOption = ThemePaletteOption.tidal,
    val useDynamicColor: Boolean = true,
    val amoledDark: Boolean = false,
    val shakeToHideAmounts: Boolean = true,
    val useMirrorForModelDownload: Boolean = true,
    val language: AppLanguageOption = AppLanguageOption.system,
    val cloudSyncEnabled: Boolean = false,
    val cloudServerUrl: String = "",
    val cloudVaultId: String = "",
    val cloudLastSyncedVersion: Long = 0L,
    val cloudLastSyncedAtMillis: Long = 0L,
) {
    fun isSourceEnabled(source: String): Boolean = when (source) {
        "wechat" -> wechatEnabled
        "alipay" -> alipayEnabled
        "googlePay" -> googlePayEnabled
        "taobao" -> taobaoEnabled
        "jd" -> jdEnabled
        "pinduoduo" -> pinduoduoEnabled
        "xianyu" -> xianyuEnabled
        "bank" -> bankEnabled
        "wallet" -> walletEnabled
        "otherPay", "unknown" -> otherPayEnabled
        else -> true
    }
}

@Serializable
data class LedgerBook(
    val createdAt: String = Instant.now().toString(),
    val updatedAt: String = Instant.now().toString(),
    val entries: List<LedgerEntry> = emptyList(),
    val periods: List<LedgerPeriod> = emptyList(),
    val aiMessages: List<LedgerAiMessage> = emptyList(),
    val aiFocusEntryIds: List<String> = emptyList(),
    val merchantCategories: Map<String, String> = emptyMap(),
    val captureTemplates: Map<String, CaptureTemplate> = emptyMap(),
    val capturePathStats: Map<String, Int> = emptyMap(),
    val captureDelayProfile: Map<String, Int> = emptyMap(),
    val captureSequence: Map<String, Int> = emptyMap(),
    val budgets: List<BudgetEnvelope> = emptyList(),
    val goals: List<SavingsGoal> = emptyList(),
    val subscriptions: List<RecurringPlan> = emptyList(),
    val settings: VaultSettings = VaultSettings(),
    val assetAccounts: List<AssetAccount> = emptyList(),
    val customRules: List<CategorizationRule> = emptyList(),
    val favoriteLocations: List<FavoriteLocation> = emptyList(),
)

fun parseIsoLocal(raw: String?): LocalDateTime {
    if (raw.isNullOrBlank()) return LocalDateTime.now()
    return runCatching {
        Instant.parse(raw).atZone(ZoneId.systemDefault()).toLocalDateTime()
    }.getOrElse {
        runCatching { LocalDateTime.parse(raw) }.getOrElse { LocalDateTime.now() }
    }
}
