package com.aline.jier.jier.engine

import com.aline.jier.jier.model.AppCategories
import com.aline.jier.jier.model.EntryType
import java.time.LocalDateTime

data class NlpExtractionResult(
    val amount: Double? = null,
    val date: LocalDateTime? = null,
    val merchant: String = "",
    val item: String = "",
    val categoryId: String? = null,
    val isIncome: Boolean = false,
) {
    val isComplete: Boolean get() = amount != null
}

object NlpParser {
    private val knownMerchants = mapOf(
        "星巴克" to "food", "瑞幸" to "food", "喜茶" to "food", "奈雪" to "food",
        "蜜雪冰城" to "food", "茶百道" to "food", "古茗" to "food", "益禾堂" to "food",
        "肯德基" to "food", "麦当劳" to "food", "必胜客" to "food", "华莱士" to "food",
        "海底捞" to "food", "西贝" to "food", "呷哺呷哺" to "food", "汉堡王" to "food",
        "全家" to "food", "罗森" to "food", "711" to "food", "便利蜂" to "food",
        "美团" to "food", "饿了么" to "food", "盒马" to "food", "叮咚买菜" to "food", "朴朴" to "food",
        "淘宝" to "shopping", "天猫" to "shopping", "京东" to "shopping", "拼多多" to "shopping",
        "闲鱼" to "shopping", "唯品会" to "shopping", "抖音" to "shopping", "小红书" to "shopping",
        "沃尔玛" to "shopping", "永辉" to "shopping",
        "滴滴" to "mobility", "高德" to "mobility", "T3" to "mobility", "曹操" to "mobility",
        "哈啰" to "mobility", "青桔" to "mobility", "中国石油" to "mobility", "中国石化" to "mobility",
        "万达" to "entertainment", "CGV" to "entertainment", "网易云" to "entertainment",
        "QQ音乐" to "entertainment", "爱奇艺" to "entertainment", "优酷" to "entertainment",
        "腾讯视频" to "entertainment", "bilibili" to "entertainment", "B站" to "entertainment",
    )

    private val amountPatterns = listOf(
        Regex("""(?:花了|花费|用了|一共|总共|总计|合计|大概|约|共)\s*(?:¥|￥)?\s*([0-9]+(?:\.[0-9]+)?)\s*(?:块钱?|元|圆)?"""),
        Regex("""(?:¥|￥)\s*([0-9]+(?:\.[0-9]+)?)"""),
        Regex("""([0-9]+(?:\.[0-9]+)?)\s*(?:块钱?|元|圆)"""),
        Regex("""(?:收入|工资|薪资|薪水|收了|赚了|进账|到账|入账|退款|报销|红包)\s*(?:¥|￥)?\s*([0-9]+(?:\.[0-9]+)?)"""),
        Regex("""([0-9]+(?:\.[0-9]+)?)"""),
    )

    private val incomeSignals = listOf(
        "收入", "工资", "薪资", "薪水", "奖金", "绩效", "收了", "赚了", "赚到",
        "进账", "到账", "入账", "转入", "退款", "报销", "红包", "收款", "利息", "分红", "补贴", "津贴", "回款",
    )

    private val dateOffsets = mapOf(
        "大前天" to -3L,
        "前天" to -2L,
        "昨天" to -1L,
        "昨晚" to -1L,
        "今天" to 0L,
        "刚才" to 0L,
        "今早" to 0L,
        "今晚" to 0L,
    )

    private val timeHints = mapOf(
        "早上" to 8, "早晨" to 8, "上午" to 10, "今早" to 8,
        "中午" to 12, "午饭" to 12, "午餐" to 12,
        "下午" to 15,
        "傍晚" to 18, "晚饭" to 18, "晚餐" to 18,
        "晚上" to 20, "今晚" to 20, "昨晚" to 20, "宵夜" to 22,
    )

    private val categoryMap = mapOf(
        "food" to listOf(
            "吃", "饭", "餐", "面", "粉", "粥", "菜", "火锅", "烧烤", "串", "奶茶", "咖啡", "拿铁",
            "水果", "零食", "小吃", "外卖", "食堂", "早餐", "午餐", "晚餐", "宵夜", "蛋糕", "面包",
            "饮料", "果汁", "茶", "酒", "啤酒", "可乐", "牛奶", "酸奶", "包子", "饺子", "雪糕",
        ),
        "mobility" to listOf(
            "打车", "滴滴", "出租", "地铁", "公交", "高铁", "火车", "飞机", "机票",
            "加油", "油费", "停车", "过路费", "高速", "骑车", "共享单车",
        ),
        "shopping" to listOf("购物", "买衣服", "买鞋", "超市", "商场", "买东西", "网购", "下单"),
        "entertainment" to listOf("电影", "唱歌", "ktv", "游戏", "充值", "会员", "vip", "视频", "音乐", "演出", "门票", "旅游"),
        "housing" to listOf("房租", "水费", "电费", "燃气", "物业", "宽带", "网费", "话费", "充话费"),
        "health" to listOf("医院", "药", "看病", "挂号", "体检", "疫苗", "牙", "眼镜"),
        "education" to listOf("学费", "培训", "课程", "书", "教材", "考试", "报名", "辅导"),
        "salary" to incomeSignals,
    )

    private val merchantPatterns = listOf(
        Regex("""[在去到]([^\d¥￥,，。\s]{2,10}?)(?:买|吃|喝|点|消费|花|用|充|加|打|坐|逛|看)"""),
        Regex("""([^\d¥￥,，。\s]{2,8}?)(?:的|家|店|那|那里|那边)"""),
    )

    private val itemPatterns = listOf(
        Regex("""(?:买了?|吃了?|喝了?|点了?|充了?|加了?|坐了?|打了?|看了?)([^\d¥￥]{1,12}?)(?:花了|用了|一共|总共|大概|约|共|$|\d|¥|￥|块|元)"""),
        Regex("""^([^\d¥￥]{2,10}?)(?:\d|花了|用了|一共)"""),
    )

    private val cnDigits = mapOf(
        '零' to 0, '〇' to 0, '一' to 1, '壹' to 1, '二' to 2, '贰' to 2, '两' to 2, '俩' to 2,
        '三' to 3, '叁' to 3, '四' to 4, '肆' to 4, '五' to 5, '伍' to 5, '六' to 6, '陆' to 6,
        '七' to 7, '柒' to 7, '八' to 8, '捌' to 8, '九' to 9, '玖' to 9,
        '十' to 10, '拾' to 10, '百' to 100, '佰' to 100, '千' to 1000, '仟' to 1000, '万' to 10000, '萬' to 10000,
    )

    fun parse(rawInput: String): NlpExtractionResult {
        val text = normalize(rawInput)
        if (text.isBlank()) return NlpExtractionResult()

        val amount = extractAmount(text)
        val isIncome = incomeSignals.any { text.contains(it) }
        val date = extractDate(text)

        var merchant = ""
        var categoryId: String? = null

        for ((name, cat) in knownMerchants) {
            if (text.contains(name, ignoreCase = true)) {
                merchant = name
                categoryId = cat
                break
            }
        }
        if (merchant.isEmpty()) {
            for (re in merchantPatterns) {
                val match = re.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
                if (match.isNotEmpty()) {
                    merchant = match
                    break
                }
            }
        }

        var item = ""
        for (re in itemPatterns) {
            val match = re.find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (match.isNotEmpty()) {
                item = match
                break
            }
        }

        if (categoryId == null) {
            if (isIncome) {
                categoryId = when {
                    text.contains("奖金") -> "bonus"
                    text.contains("副业") || text.contains("兼职") -> "freelance"
                    text.contains("理财") || text.contains("分红") || text.contains("利息") -> "investment"
                    else -> "salary"
                }
            } else {
                for ((cat, kws) in categoryMap) {
                    if (cat == "salary") continue
                    if (kws.any { text.contains(it, ignoreCase = true) }) {
                        categoryId = cat
                        break
                    }
                }
            }
        }
        if (categoryId == null) {
            categoryId = if (isIncome) AppCategories.incomeCategories.first().id else "daily"
        }

        return NlpExtractionResult(
            amount = amount,
            date = date,
            merchant = merchant,
            item = item,
            categoryId = categoryId,
            isIncome = isIncome,
        )
    }

    private fun extractAmount(text: String): Double? {
        for (re in amountPatterns) {
            val m = re.find(text) ?: continue
            val value = m.groupValues.getOrNull(1)?.toDoubleOrNull()
            if (value != null && value > 0) return value
        }
        return null
    }

    private fun extractDate(text: String): LocalDateTime {
        var dt = LocalDateTime.now()
        for ((kw, offset) in dateOffsets) {
            if (text.contains(kw)) {
                dt = dt.plusDays(offset)
                break
            }
        }
        Regex("""(\d{1,2})[号日]""").find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { day ->
            if (day in 1..31) {
                dt = runCatching { dt.withDayOfMonth(day) }.getOrElse { dt }
            }
        }
        for ((kw, hour) in timeHints) {
            if (text.contains(kw)) {
                dt = dt.withHour(hour).withMinute(0).withSecond(0)
                break
            }
        }
        return dt
    }

    private fun normalize(raw: String): String {
        var s = raw.trim()
        s = Regex("""(\d+)块(\d+)毛?""").replace(s) { "${it.groupValues[1]}.${it.groupValues[2]}元" }
        s = Regex("""(\d+)点(\d+)""").replace(s) { "${it.groupValues[1]}.${it.groupValues[2]}" }
        s = Regex("""(\d+)毛钱?""").replace(s) {
            val v = (it.groupValues[1].toIntOrNull() ?: 0) * 0.1
            "${"%.1f".format(v)}元"
        }
        // Convert Chinese numerals before 元/块
        s = Regex("""([零〇一壹二贰两俩三叁四肆五伍六陆七柒八捌九玖十拾百佰千仟万萬点]+)(?=[块钱元圆])""").replace(s) {
            val parsed = chineseToNumber(it.groupValues[1])
            if (parsed != null) {
                if (parsed % 1.0 == 0.0) parsed.toInt().toString() else parsed.toString()
            } else it.value
        }
        return s
    }

    fun chineseToNumber(s: String): Double? {
        if (s.isEmpty()) return null
        val dotIdx = s.indexOf('点')
        if (dotIdx >= 0) {
            val intPart = if (dotIdx > 0) chineseToNumber(s.substring(0, dotIdx)) ?: return null else 0.0
            val fracStr = s.substring(dotIdx + 1)
            var frac = 0.0
            var place = 0.1
            for (ch in fracStr) {
                val d = cnDigits[ch] ?: return null
                if (d >= 10) return null
                frac += d * place
                place *= 0.1
            }
            return intPart + frac
        }
        var total = 0L
        var section = 0L
        var current = 0L
        for (ch in s) {
            val v = cnDigits[ch] ?: return null
            when {
                v < 10 -> current = v.toLong()
                v == 10000 -> {
                    section = (section + current) * 10000
                    total += section
                    section = 0
                    current = 0
                }
                else -> {
                    val unit = v.toLong()
                    val digit = if (current == 0L && unit == 10L && section == 0L && total == 0L) 1L else current
                    section += digit * unit
                    current = 0
                }
            }
        }
        return (total + section + current).toDouble()
    }
}
