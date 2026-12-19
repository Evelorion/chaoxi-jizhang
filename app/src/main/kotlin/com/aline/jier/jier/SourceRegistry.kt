package com.aline.jier.jier

/**
 * 通知来源登记表。
 *
 * 老版本只认十几个写死的包名，结果招商银行、云闪付、PayPal 这类银行/钱包的通知
 * 根本进不来 —— 用户看到的是"通知总是抓不全"。
 *
 * 现在改成两段式：
 * 1. 认识的 App 直接用它登记好的来源（微信 / 支付宝 / 银行卡 / 钱包 …）；
 * 2. 不认识的 App 也不直接丢，先看通知内容像不像一笔钱（[SourcePolicy]），
 *    像就临时按「其他应用」收下来，并出现在设置页的「通知来源」里，
 *    用户点一下就能长期信任这个 App。
 */
object SourceRegistry {
    const val SOURCE_WECHAT = "wechat"
    const val SOURCE_ALIPAY = "alipay"
    const val SOURCE_GOOGLE_PAY = "googlePay"
    const val SOURCE_TAOBAO = "taobao"
    const val SOURCE_JD = "jd"
    const val SOURCE_PINDUODUO = "pinduoduo"
    const val SOURCE_XIANYU = "xianyu"
    const val SOURCE_BANK = "bank"
    const val SOURCE_WALLET = "wallet"
    const val SOURCE_OTHER_PAY = "otherPay"

    data class SourceApp(
        val packageName: String,
        val label: String,
        val source: String,
    )

    private val apps: Map<String, SourceApp> = buildMap {
        fun register(packageName: String, label: String, source: String) {
            put(packageName, SourceApp(packageName, label, source))
        }

        // 国内支付 / 电商 / 生活出行
        register("com.tencent.mm", "微信", SOURCE_WECHAT)
        register("com.tencent.mobileqq", "QQ", SOURCE_WALLET)
        register("com.eg.android.AlipayGphone", "支付宝", SOURCE_ALIPAY)
        register("com.taobao.taobao", "淘宝", SOURCE_TAOBAO)
        register("com.tmall.wireless", "天猫", SOURCE_TAOBAO)
        register("com.jingdong.app.mall", "京东", SOURCE_JD)
        register("com.jd.jrapp", "京东金融", SOURCE_WALLET)
        register("com.xunmeng.pinduoduo", "拼多多", SOURCE_PINDUODUO)
        register("com.taobao.idlefish", "闲鱼", SOURCE_XIANYU)
        register("com.unionpay", "云闪付", SOURCE_WALLET)
        register("com.unionpay.uppay", "云闪付", SOURCE_WALLET)
        register("cn.gov.pbc.dcep", "数字人民币", SOURCE_WALLET)
        register("com.chinatelecom.bestpayclient", "翼支付", SOURCE_WALLET)
        register("com.sankuai.meituan", "美团", SOURCE_WALLET)
        register("com.sankuai.meituan.takeoutnew", "美团外卖", SOURCE_WALLET)
        register("me.ele", "饿了么", SOURCE_WALLET)
        register("com.wudaokou.hippo", "盒马", SOURCE_WALLET)
        register("com.pupumall.customer", "朴朴超市", SOURCE_WALLET)
        register("com.yaya.zone", "叮咚买菜", SOURCE_WALLET)
        register("com.sdu.didi.psnger", "滴滴出行", SOURCE_WALLET)
        register("com.MobileTicket", "铁路12306", SOURCE_WALLET)
        register("ctrip.android.view", "携程旅行", SOURCE_WALLET)
        register("com.Qunar", "去哪儿旅行", SOURCE_WALLET)
        register("com.taobao.trip", "飞猪旅行", SOURCE_WALLET)
        register("com.ss.android.ugc.aweme", "抖音", SOURCE_WALLET)
        register("com.xingin.xhs", "小红书", SOURCE_WALLET)

        // 系统与主流国产 ROM 短信应用（用于捕获银行动账短信）
        register("com.android.mms", "短信通知", SOURCE_BANK)
        register("com.google.android.apps.messaging", "Google 信息", SOURCE_BANK)
        register("com.samsung.android.messaging", "三星信息", SOURCE_BANK)
        register("com.huawei.message", "华为信息", SOURCE_BANK)
        register("com.hihonor.mms", "荣耀信息", SOURCE_BANK)
        register("com.coloros.mms", "OPPO 信息", SOURCE_BANK)
        register("com.oplus.mms", "系统信息", SOURCE_BANK)
        register("com.oneplus.mms", "一加信息", SOURCE_BANK)
        register("com.vivo.message", "vivo 信息", SOURCE_BANK)
        register("com.evelorion.messages", "短信", SOURCE_BANK)
        register("org.fossify.messages", "短信", SOURCE_BANK)

        // 香港银行与电子钱包
        register("com.bochk.app.aos", "中银香港 (BOCHK)", SOURCE_BANK)
        register("com.bochk.bocpay", "BoC Pay+", SOURCE_WALLET)
        register("hk.com.hsbc.hsbchkmobilebanking", "汇丰香港 (HSBC HK)", SOURCE_BANK)
        register("com.hsbc.payme", "PayMe", SOURCE_WALLET)
        register("hk.alipay.wallet", "AlipayHK", SOURCE_WALLET)
        register("com.octopuscards.nfc_reader", "八达通 Octopus", SOURCE_WALLET)
        register("com.hangseng.rbmobile", "恒生银行 (Hang Seng)", SOURCE_BANK)
        register("com.zhongan.ibank", "众安银行 (ZA Bank)", SOURCE_BANK)
        register("com.mox.mobile", "Mox Bank", SOURCE_BANK)

        // 国际钱包
        register("com.google.android.apps.walletnfcrel", "Google Pay", SOURCE_GOOGLE_PAY)
        register("com.google.android.apps.nbu.paisa.user", "Google Pay", SOURCE_GOOGLE_PAY)
        register("com.samsung.android.spay", "Samsung Pay", SOURCE_WALLET)
        register("com.huawei.wallet", "华为钱包", SOURCE_WALLET)
        register("com.mipay.wallet", "小米钱包", SOURCE_WALLET)
        register("com.paypal.android.p2pmobile", "PayPal", SOURCE_WALLET)
        register("com.venmo", "Venmo", SOURCE_WALLET)
        register("com.squareup.cash", "Cash App", SOURCE_WALLET)
        register("com.revolut.revolut", "Revolut", SOURCE_WALLET)
        register("com.transferwise.android", "Wise", SOURCE_WALLET)
        register("com.monzo.android", "Monzo", SOURCE_WALLET)
        register("com.bunq.android", "bunq", SOURCE_WALLET)
        register("com.n26.app", "N26", SOURCE_WALLET)
        register("com.chase.sig.android", "Chase", SOURCE_BANK)
        register("com.hsbc.hsbc", "HSBC", SOURCE_BANK)
        register("com.americanexpress.android.acctsvcs.us", "American Express", SOURCE_BANK)

        // 国有大行 / 股份制银行 / 常用银行卡 App
        register("com.icbc", "工商银行", SOURCE_BANK)
        register("com.icbc.im", "工商银行", SOURCE_BANK)
        register("com.chinamworld.main", "建设银行", SOURCE_BANK)
        register("com.android.bankabc", "农业银行", SOURCE_BANK)
        register("com.chinamworld.bocmbci", "中国银行", SOURCE_BANK)
        register("com.bankcomm.Bankcomm", "交通银行", SOURCE_BANK)
        register("com.yitong.mbank.psbc", "邮储银行", SOURCE_BANK)
        register("com.cmbchina", "招商银行", SOURCE_BANK)
        register("cmb.pb", "招商银行", SOURCE_BANK)
        register("com.ecitic.bank.mobile", "中信银行", SOURCE_BANK)
        register("cn.com.spdb.mobilebank.per", "浦发银行", SOURCE_BANK)
        register("com.cib.bank", "兴业银行", SOURCE_BANK)
        register("cn.com.cmbc.newmbank", "民生银行", SOURCE_BANK)
        register("com.cebbank.mobile.cemb", "光大银行", SOURCE_BANK)
        register("com.pingan.paces.ccms", "平安银行", SOURCE_BANK)
        register("com.cgbchina.xpt", "广发银行", SOURCE_BANK)
        register("com.hxb.mobile", "华夏银行", SOURCE_BANK)
        register("com.bankofbeijing.mobilebank", "北京银行", SOURCE_BANK)
        register("com.shbosc.mobilebank", "上海银行", SOURCE_BANK)
        register("com.csii.zjrcu", "农商银行", SOURCE_BANK)
        register("com.creditcard.chinamworld", "银行信用卡", SOURCE_BANK)
        register("com.cmbchina.ccd.pluto.cmbActivity", "掌上生活", SOURCE_BANK)
        register("com.bankcomm.maidanba", "买单吧", SOURCE_BANK)
        register("com.citiccard.mobilebank", "动卡空间", SOURCE_BANK)
        register("com.ccb.longjiLife", "建行生活", SOURCE_BANK)
        register("com.unionpay.tsmservice", "银联", SOURCE_BANK)
    }

    fun lookup(packageName: String): SourceApp? = apps[packageName]

    fun isKnown(packageName: String): Boolean = apps.containsKey(packageName)

    fun labelFor(packageName: String): String = apps[packageName]?.label ?: packageName

    fun all(): List<SourceApp> = apps.values.sortedBy { it.label }

    /** 来源的中文名，给设置页和详情用。 */
    fun sourceLabel(source: String): String = when (source) {
        SOURCE_WECHAT -> "微信"
        SOURCE_ALIPAY -> "支付宝"
        SOURCE_GOOGLE_PAY -> "Google Pay"
        SOURCE_TAOBAO -> "淘宝"
        SOURCE_JD -> "京东"
        SOURCE_PINDUODUO -> "拼多多"
        SOURCE_XIANYU -> "闲鱼"
        SOURCE_BANK -> "银行卡"
        SOURCE_WALLET -> "数字钱包"
        SOURCE_OTHER_PAY -> "其他应用"
        else -> "通知"
    }
}
