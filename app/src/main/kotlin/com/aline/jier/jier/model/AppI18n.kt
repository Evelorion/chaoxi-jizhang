package com.aline.jier.jier.model

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
enum class AppLanguageOption(val label: String) {
    system("跟随系统"),
    zh("简体中文"),
    en("English"),
    ja("日本語"),
}

enum class UiLang { ZH, EN, JA }

val LocalUiLang = staticCompositionLocalOf { UiLang.ZH }

object AppI18n {
    @Volatile
    var currentLang: UiLang = UiLang.ZH

    fun resolve(option: AppLanguageOption, locale: Locale = Locale.getDefault()): UiLang = when (option) {
        AppLanguageOption.zh -> UiLang.ZH
        AppLanguageOption.en -> UiLang.EN
        AppLanguageOption.ja -> UiLang.JA
        AppLanguageOption.system -> when (locale.language.lowercase()) {
            "ja" -> UiLang.JA
            "en" -> UiLang.EN
            else -> UiLang.ZH
        }
    }

    fun sync(option: AppLanguageOption, locale: Locale = Locale.getDefault()): UiLang {
        val resolved = resolve(option, locale)
        currentLang = resolved
        return resolved
    }

    fun t(zh: String, en: String, ja: String): String = when (currentLang) {
        UiLang.ZH -> zh
        UiLang.EN -> en
        UiLang.JA -> ja
    }
}

@Composable
@ReadOnlyComposable
fun tr(zh: String, en: String, ja: String): String = when (LocalUiLang.current) {
    UiLang.ZH -> zh
    UiLang.EN -> en
    UiLang.JA -> ja
}

@Composable
@ReadOnlyComposable
fun AppLanguageOption.localizedLabel(): String = when (this) {
    AppLanguageOption.system -> tr("跟随系统", "Follow System", "システム設定に従う")
    AppLanguageOption.zh -> "简体中文"
    AppLanguageOption.en -> "English"
    AppLanguageOption.ja -> "日本語"
}

fun EntryType.localizedLabel(): String = when (this) {
    EntryType.expense -> AppI18n.t("支出", "Expense", "支出")
    EntryType.income -> AppI18n.t("收入", "Income", "収入")
    EntryType.transfer -> AppI18n.t("转账", "Transfer", "振替")
}

fun AppCategory.localizedName(): String = when (id) {
    "daily" -> AppI18n.t("日常消费", "Daily", "日用品")
    "food" -> AppI18n.t("餐饮", "Food", "食費")
    "housing" -> AppI18n.t("住房", "Housing", "住居")
    "mobility" -> AppI18n.t("出行", "Transit", "交通")
    "shopping" -> AppI18n.t("购物", "Shopping", "買物")
    "health" -> AppI18n.t("健康", "Health", "医療")
    "education" -> AppI18n.t("学习", "Learning", "学習")
    "family" -> AppI18n.t("家庭", "Family", "家族")
    "pets" -> AppI18n.t("宠物", "Pets", "ペット")
    "travel" -> AppI18n.t("旅行", "Travel", "旅行")
    "entertainment" -> AppI18n.t("娱乐", "Fun", "娯楽")
    "digital" -> AppI18n.t("数码服务", "Digital", "デジタル")
    "fitness" -> AppI18n.t("运动", "Fitness", "運動")
    "salary" -> AppI18n.t("工资", "Salary", "給与")
    "bonus" -> AppI18n.t("奖金", "Bonus", "賞与")
    "freelance" -> AppI18n.t("副业", "Side Gig", "副業")
    "investment" -> AppI18n.t("投资", "Invest", "投資")
    "transfer" -> AppI18n.t("转账", "Transfer", "振替")
    else -> name
}

fun PaymentChannel.localizedLabel(): String = when (this) {
    PaymentChannel.cash -> AppI18n.t("现金", "Cash", "現金")
    PaymentChannel.bankCard -> AppI18n.t("银行卡", "Bank Card", "銀行カード")
    PaymentChannel.wechatPay -> AppI18n.t("微信支付", "WeChat Pay", "WeChat Pay")
    PaymentChannel.alipay -> AppI18n.t("支付宝", "Alipay", "Alipay")
    PaymentChannel.googlePay -> "Google Pay"
    PaymentChannel.wallet -> AppI18n.t("数字钱包", "Wallet", "電子マネー")
    PaymentChannel.savings -> AppI18n.t("储蓄账户", "Savings", "貯蓄口座")
    PaymentChannel.other -> AppI18n.t("其他渠道", "Other", "その他")
}

fun ThemeModeOption.localizedLabel(): String = when (this) {
    ThemeModeOption.system -> AppI18n.t("跟随系统", "System", "システム")
    ThemeModeOption.light -> AppI18n.t("浅色模式", "Light", "ライト")
    ThemeModeOption.dark -> AppI18n.t("深色模式", "Dark", "ダーク")
}

fun ThemePaletteOption.localizedLabel(): String = when (this) {
    ThemePaletteOption.tidal -> AppI18n.t("潮汐海蓝", "Tidal Blue", "タイダルブルー")
    ThemePaletteOption.greenApple -> AppI18n.t("青柠森绿", "Forest Lime", "フォレストライム")
    ThemePaletteOption.lavender -> AppI18n.t("暮光薰衣草", "Twilight Lavender", "トワイライトラベンダー")
    ThemePaletteOption.catppuccin -> AppI18n.t("猫薄荷蓝", "Catppuccin", "カプチーノブルー")
    ThemePaletteOption.tokyoNight -> AppI18n.t("东京夜靛", "Tokyo Night", "東京ナイト")
    ThemePaletteOption.strawberry -> AppI18n.t("珊瑚草莓", "Coral Berry", "コーラルベリー")
    ThemePaletteOption.midnight -> AppI18n.t("午夜深紫", "Midnight", "ミッドナイト")
    ThemePaletteOption.monochrome -> AppI18n.t("极简黑白", "Monochrome", "モノクローム")
}

fun LocationTrackingMode.localizedLabel(): String = when (this) {
    LocationTrackingMode.off -> AppI18n.t("关闭", "Off", "オフ")
    LocationTrackingMode.foregroundLazy -> AppI18n.t("前台按需", "On-Demand", "フォアグラウンド")
    LocationTrackingMode.backgroundPrecise -> AppI18n.t("精准定位", "Precise GPS", "高精度 GPS")
    LocationTrackingMode.ipRough -> AppI18n.t("粗略城市", "City IP", "都市レベル")
}

fun LocationTrackingMode.localizedDesc(): String = when (this) {
    LocationTrackingMode.off -> AppI18n.t("不获取也不记录消费位置", "Do not record locations", "位置情報を記録しない")
    LocationTrackingMode.foregroundLazy -> AppI18n.t("记账时优先使用近期缓存位置，省电隐私", "Use recent cached location while saving battery", "省電力で直近の位置情報を使用")
    LocationTrackingMode.backgroundPrecise -> AppI18n.t("每次记账刷新 GPS / 网络坐标并匹配常用地点", "Refresh GPS coordinates per entry and match places", "記録ごとに GPS 座標を更新し場所を照合")
    LocationTrackingMode.ipRough -> AppI18n.t("仅通过 IP 获取城市级位置，不申请定位权限", "Resolve city via IP without location permission", "位置権限なしで IP から都市を推定")
}
