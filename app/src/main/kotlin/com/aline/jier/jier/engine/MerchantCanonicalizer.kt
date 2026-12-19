package com.aline.jier.jier.engine

import com.aline.jier.jier.model.LedgerEntry

/**
 * 商户实体归一化与别名归并引擎（对应 docs/06 商户别名归并规划）：
 * - 将中英文简称/收单代称归并为统一品牌名（如 "MCD 03291" 与 "麦当劳成都001店" → "麦当劳"）
 * - 剥离收单通道前缀（财付通- / 支付宝- / 银联-）与公司工商后缀
 * - 对未收录在品牌词典中的连锁门店，自动剥离括号分店名、城市门店号与 POS 终端编号
 */
object MerchantCanonicalizer {

    private val genericPlaceholders = setOf(
        "未识别商户", "未识别对象", "自动记账", "未知商户", "未知", "未识别",
    )

    private val channelOnlyLabels = setOf(
        "银行", "银行卡", "钱包", "数字钱包", "微信", "微信支付", "支付宝", "其他应用",
        "wechat", "wechat pay", "tenpay", "wxp", "alipay",
    )

    private val acquirerPrefixRegex = Regex(
        """^(?:财付通|財付通|支付宝|支付寶|微信支付|银联|銀聯|云闪付|雲閃付|美团支付|京东支付|网银在线|特约商户|收单商户|POS消费|消费)\s*[-—:：·/]\s*""",
        RegexOption.IGNORE_CASE,
    )

    private val legalSuffixRegex = Regex(
        """(?:\(中国\)|（中国）)?(?:有限责任公司|股份有限公司|餐饮管理有限公司|商业管理有限公司|商业有限公司|信息技术有限公司|网络技术有限公司|电子商务有限公司|科技有限公司|商贸有限公司|贸易有限公司|实业有限公司|有限公司|分公司|总公司|平台商户|特约商户|个体工商户|商户)$""",
    )

    // Trailing parenthetical branch like "(成都春熙路店)", "（南山万象天地分店）", "[03291店]"
    private val trailingParenBranchRegex = Regex(
        """\s*[(（\[【][^()（）\[\]【】]{1,24}?(?:分?店|门店|支行|商场|广场|中心|大厦|机场|高铁|地铁|站|号|楼|层|[0-9]{2,6})[)）\]】]$""",
    )

    // Trailing POS / store numbers like " 03291", "#1024", "-008", " NO.88", " 001号店", " 002店"
    private val trailingCodeOrNumberStoreRegex = Regex(
        """(?:\s*[-_#]\s*[A-Za-z0-9]{2,10}|\s+(?:NO\.?|No\.?)\s*\d{1,8}|\s+\d{2,8}(?:号?分?店)?|\d{3,8}号?(?:分?店)?)$""",
    )

    // Unknown Chinese chain + city/district + numbered branch: e.g. "老娘舅杭州西湖002店", "木屋烧烤深圳南山店"
    private val chineseCityNumberedBranchRegex = Regex(
        """^([\u4e00-\u9fa5A-Za-z]{2,10}?)(?:北京|上海|广州|深圳|成都|杭州|武汉|重庆|南京|西安|苏州|天津|长沙|郑州|东莞|青岛|沈阳|宁波|昆明|福州|厦门|合肥|佛山|珠海|无锡|济南|大连|哈尔滨|长春|石家庄|太原|南昌|南宁|贵阳|海口|兰州|银川|西宁|乌鲁木齐|香港|九龙|新界|澳门)[\u4e00-\u9fa50-9]{0,10}?(?:分店|门店|旗舰店|直营店|专卖店|店)$""",
    )

    private val chineseNumberedStoreTailRegex = Regex(
        """^([\u4e00-\u9fa5A-Za-z]{2,12}?)\d{2,6}号?(?:分?店|门店)$""",
    )

    /**
     * 品牌别名映射表（具体消费品牌在前，支付/收单平台殿后，避免 "财付通-麦当劳" 被误归为腾讯）。
     */
    private val brandAliases: List<Pair<Regex, String>> = listOf(
        // 西式快餐 / 连锁餐饮
        Regex("""麦当劳|麥當勞|金拱门|McDonald(?:'s)?|(?:^|[^A-Za-z])MCD(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "麦当劳",
        Regex("""肯德基|百胜餐饮|(?:^|[^A-Za-z])KFC(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "肯德基",
        Regex("""汉堡王|漢堡王|BURGER\s*KING""", RegexOption.IGNORE_CASE) to "汉堡王",
        Regex("""必胜客|必勝客|PIZZA\s*HUT""", RegexOption.IGNORE_CASE) to "必胜客",
        Regex("""达美乐|達美樂|DOMINO(?:'S)?""", RegexOption.IGNORE_CASE) to "达美乐",
        Regex("""赛百味|(?:^|[^A-Za-z])SUBWAY(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "赛百味",
        Regex("""塔斯汀""") to "塔斯汀",
        Regex("""萨莉亚|薩莉亞|SAIZERIYA""", RegexOption.IGNORE_CASE) to "萨莉亚",
        Regex("""海底捞|海底撈|HAIDILAO""", RegexOption.IGNORE_CASE) to "海底捞",
        Regex("""吉野家|YOSHINOYA""", RegexOption.IGNORE_CASE) to "吉野家",
        Regex("""食其家|(?:^|[^A-Za-z])SUKIYA(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "食其家",
        Regex("""大家乐|大家樂|CAFE\s*DE\s*CORAL""", RegexOption.IGNORE_CASE) to "大家乐",
        Regex("""大快活|FAIRWOOD""", RegexOption.IGNORE_CASE) to "大快活",
        Regex("""太兴|太興|TAI\s*HING""", RegexOption.IGNORE_CASE) to "太兴",
        Regex("""谭仔|譚仔|TAMJAI""", RegexOption.IGNORE_CASE) to "谭仔",
        Regex("""老乡鸡""") to "老乡鸡",
        Regex("""真功夫""") to "真功夫",
        Regex("""外婆家""") to "外婆家",
        Regex("""费大厨""") to "费大厨",
        Regex("""太二酸菜鱼|太二""") to "太二酸菜鱼",

        // 咖啡 / 茶饮烘焙
        Regex("""星巴克|STARBUCKS|(?:^|[^A-Za-z])SBUX(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "星巴克",
        Regex("""瑞幸|luckin""", RegexOption.IGNORE_CASE) to "瑞幸咖啡",
        Regex("""库迪|(?:^|[^A-Za-z])COTTI(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "库迪咖啡",
        Regex("""(?:^|[^A-Za-z])MANNER(?:\s*COFFEE)?(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "Manner咖啡",
        Regex("""TIM\s*HORTONS|(?:^|[^A-Za-z])TIMS(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "Tims咖啡",
        Regex("""太平洋咖啡|PACIFIC\s*COFFEE""", RegexOption.IGNORE_CASE) to "太平洋咖啡",
        Regex("""喜茶|HEYTEA""", RegexOption.IGNORE_CASE) to "喜茶",
        Regex("""奈雪|NAYUKI""", RegexOption.IGNORE_CASE) to "奈雪的茶",
        Regex("""霸王茶姬|CHAGEE""", RegexOption.IGNORE_CASE) to "霸王茶姬",
        Regex("""蜜雪冰城|MIXUE""", RegexOption.IGNORE_CASE) to "蜜雪冰城",
        Regex("""茶百道|CHABAIDAO""", RegexOption.IGNORE_CASE) to "茶百道",
        Regex("""古茗|GOODME""", RegexOption.IGNORE_CASE) to "古茗",
        Regex("""茶颜悦色""") to "茶颜悦色",
        Regex("""一点点|1點點""") to "一点点",
        Regex("""好利来|HOLILAND""", RegexOption.IGNORE_CASE) to "好利来",
        Regex("""鲍师傅""") to "鲍师傅",

        // 商超 / 便利店 / 零售药妆
        Regex("""7-ELEVEN|7ELEVEN|7-11|柒一拾壹""", RegexOption.IGNORE_CASE) to "7-ELEVEN",
        Regex("""全家便利|FAMILY\s*MART""", RegexOption.IGNORE_CASE) to "全家便利店",
        Regex("""罗森|羅森|(?:^|[^A-Za-z])LAWSON(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "罗森",
        Regex("""OK便利店|CIRCLE\s*K""", RegexOption.IGNORE_CASE) to "OK便利店",
        Regex("""盒马|上海盒马|HEMA""", RegexOption.IGNORE_CASE) to "盒马",
        Regex("""山姆|沃尔玛|沃爾瑪|SAM'?S\s*CLUB|WALMART""", RegexOption.IGNORE_CASE) to "山姆/沃尔玛",
        Regex("""开市客|(?:^|[^A-Za-z])COSTCO(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "开市客",
        Regex("""叮咚买菜""") to "叮咚买菜",
        Regex("""朴朴超市|朴朴""") to "朴朴超市",
        Regex("""百佳|PARKNSHOP""", RegexOption.IGNORE_CASE) to "百佳超市",
        Regex("""惠康|WELLCOME""", RegexOption.IGNORE_CASE) to "惠康超市",
        Regex("""屈臣氏|WATSONS""", RegexOption.IGNORE_CASE) to "屈臣氏",
        Regex("""万宁|萬寧|MANNINGS""", RegexOption.IGNORE_CASE) to "万宁",
        Regex("""优衣库|優衣庫|UNIQLO""", RegexOption.IGNORE_CASE) to "优衣库",
        Regex("""无印良品|(?:^|[^A-Za-z])MUJI(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "无印良品",
        Regex("""宜家|(?:^|[^A-Za-z])IKEA(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "宜家",
        Regex("""迪卡侬|迪卡儂|DECATHLON""", RegexOption.IGNORE_CASE) to "迪卡侬",

        // 出行 / 交通 / 物流
        Regex("""美团打车""") to "美团打车",
        Regex("""美团单车""") to "美团单车",
        Regex("""滴滴出行|滴滴打车|滴滴|小桔科技""", RegexOption.IGNORE_CASE) to "滴滴出行",
        Regex("""高德打车|高德地图""") to "高德打车",
        Regex("""曹操出行""") to "曹操出行",
        Regex("""T3出行""", RegexOption.IGNORE_CASE) to "T3出行",
        Regex("""哈啰出行|哈啰单车|哈啰""") to "哈啰出行",
        Regex("""特来电""") to "特来电",
        Regex("""星星充电""") to "星星充电",
        Regex("""港铁|港鐵|(?:^|[^A-Za-z])MTR(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "港铁",
        Regex("""八达通|八達通|OCTOPUS""", RegexOption.IGNORE_CASE) to "八达通",
        Regex("""12306|中国铁路|铁路客票""") to "12306铁路",
        Regex("""中国石化|中石化|SINOPEC""", RegexOption.IGNORE_CASE) to "中石化",
        Regex("""中国石油|中石油|PETROCHINA""", RegexOption.IGNORE_CASE) to "中石油",
        Regex("""顺丰|順豐|SF\s*EXPRESS""", RegexOption.IGNORE_CASE) to "顺丰速运",
        Regex("""携程|CTRIP|TRIP\.COM""", RegexOption.IGNORE_CASE) to "携程",

        // 医疗买药 / 商超补充 / 水电网
        Regex("""美团买药""") to "美团买药",
        Regex("""京东大药房|京东健康""") to "京东健康",
        Regex("""美宜佳""") to "美宜佳",
        Regex("""永辉超市|永辉""") to "永辉超市",
        Regex("""大润发""") to "大润发",
        Regex("""胖东来""") to "胖东来",
        Regex("""名创优品|MINISO""", RegexOption.IGNORE_CASE) to "名创优品",
        Regex("""唯品会""") to "唯品会",
        Regex("""得物""") to "得物",
        Regex("""国家电网|网上国网""") to "国家电网",
        Regex("""南方电网""") to "南方电网",

        // 外卖 / 电商平台
        Regex("""美团外卖|(?:^|[^A-Za-z])KEETA(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "美团外卖",
        Regex("""北京三快|三快在线|美团点评|美团|美團""") to "美团",
        Regex("""拉扎斯|饿了么""") to "饿了么",
        Regex("""拼多多|寻梦信息""") to "拼多多",
        Regex("""淘宝|浙江天猫|天猫超市|天猫|阿里巴巴""") to "淘宝",
        Regex("""京东世纪|京东商城|京东到家|京东|网银在线""") to "京东",
        Regex("""闲鱼""") to "闲鱼",
        Regex("""抖音支付|抖音商城|抖音""") to "抖音",
        Regex("""小红书""") to "小红书",

        // 数码 / 通信 / 收单兜底
        Regex("""Apple\s*Store|iTunes|Apple\.com|苹果公司""", RegexOption.IGNORE_CASE) to "Apple",
        Regex("""STEAM\s*GAMES|STEAMPOWERED|(?:^|[^A-Za-z])STEAM(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "Steam",
        Regex("""哔哩哔哩|宽娱数码|BILIBILI""", RegexOption.IGNORE_CASE) to "哔哩哔哩",
        Regex("""中国移动|移动通信|(?:^|[^A-Za-z])CMHK(?:[^A-Za-z]|$)""", RegexOption.IGNORE_CASE) to "中国移动",
        Regex("""中国联通|联通""") to "中国联通",
        Regex("""中国电信|电信""") to "中国电信",
        Regex("""支付宝\(中国\)|蚂蚁集团|花呗""") to "支付宝",
        Regex("""财付通|財付通|腾讯科技|腾讯计算机""") to "腾讯",
    )

    private val multiCategoryPlatforms = setOf(
        "美团", "淘宝", "京东", "拼多多", "闲鱼", "抖音", "小红书",
        "支付宝", "腾讯", "微信", "微信支付", "银行", "银行卡", "钱包", "其他应用",
    )

    /** 判断是否为跨品类综合平台/收单渠道（此类商户需结合商品/伴随消息或大模型判断具体品类，不可盲目套用单一固定分类）。 */
    fun isMultiCategoryPlatform(canonical: String): Boolean {
        val trimmed = canonical.trim()
        return trimmed.isEmpty() || trimmed in multiCategoryPlatforms || trimmed.lowercase() in channelOnlyLabels
    }

    fun canonicalize(rawMerchant: String, rawBody: String = ""): String {
        val rawTrimmed = rawMerchant.trim()
        var cleaned = if (rawTrimmed in genericPlaceholders) "" else rawTrimmed
        if (cleaned.isNotEmpty()) {
            repeat(2) {
                cleaned = cleaned.replace(acquirerPrefixRegex, "").trim()
                cleaned = cleaned.replace(legalSuffixRegex, "").trim()
            }
        }
        val candidate = if (cleaned in genericPlaceholders) "" else cleaned
        val isPlaceholder = candidate.isBlank() || candidate in genericPlaceholders || candidate.lowercase() in channelOnlyLabels
        val combined = "$candidate $rawBody"

        for ((pattern, canonical) in brandAliases) {
            if ((!isPlaceholder && pattern.containsMatchIn(candidate)) ||
                (isPlaceholder && rawBody.isNotBlank() && pattern.containsMatchIn(combined))
            ) {
                return canonical
            }
        }

        if (candidate.isBlank() || candidate in genericPlaceholders) return ""
        return stripBranchAndStoreNoise(candidate)
    }

    /**
     * 对未命中固定品牌词典的商户，温和剥离门店编号、括号分店后缀与 POS 终端号。
     */
    fun stripBranchAndStoreNoise(merchant: String): String {
        var current = merchant.trim()
        if (current.length <= 2) return current

        val noParenInitial = current.replace(trailingParenBranchRegex, "").trim()
        if (noParenInitial.length >= 2) current = noParenInitial

        chineseCityNumberedBranchRegex.matchEntire(current)?.groupValues?.getOrNull(1)?.trim()?.let { base ->
            if (base.length >= 2) current = base
        }
        chineseNumberedStoreTailRegex.matchEntire(current)?.groupValues?.getOrNull(1)?.trim()?.let { base ->
            if (base.length >= 2) current = base
        }

        repeat(2) {
            val noParen = current.replace(trailingParenBranchRegex, "").trim()
            if (noParen.length >= 2) current = noParen

            val noCode = current.replace(trailingCodeOrNumberStoreRegex, "").trim()
            if (noCode.length >= 2) current = noCode
        }
        return current.trim().ifBlank { merchant.trim() }
    }

    /**
     * 供统计、排行榜、订阅雷达、异常检测统一使用的归并键：
     * 即使历史账本中已存了 "MCD 03291" 与 "麦当劳成都001店"，也会实时归并为 "麦当劳"。
     */
    fun groupKey(entry: LedgerEntry): String {
        val raw = entry.merchant.trim()
        if (raw.isEmpty()) return ""
        return canonicalize(raw, entry.title).ifBlank { raw }
    }

    /**
     * 判断一条流水是否匹配用户查询的商户名（支持别名双向互通：查"麦当劳"或"MCD"都能命中"MCD 03291"与"麦当劳成都001店"）。
     */
    fun matchesMerchantFilter(entry: LedgerEntry, queryMerchant: String): Boolean {
        val q = queryMerchant.trim()
        if (q.isEmpty()) return true
        val qLower = q.lowercase()
        if (entry.merchant.lowercase().contains(qLower) ||
            entry.title.lowercase().contains(qLower) ||
            entry.note.lowercase().contains(qLower) ||
            entry.counterpartyName.lowercase().contains(qLower)
        ) {
            return true
        }
        val canonicalQuery = canonicalize(q).lowercase()
        if (canonicalQuery.isBlank()) return false
        val canonicalEntry = canonicalize(entry.merchant, "${entry.title} ${entry.note}").lowercase()
        return canonicalEntry.isNotBlank() &&
            (canonicalEntry == canonicalQuery || canonicalEntry.contains(canonicalQuery) || canonicalQuery.contains(canonicalEntry))
    }

    /**
     * 在商户分类缓存中查找（兼容精确键与归一化品牌键）。
     */
    fun lookupMerchantCategory(
        merchantCategories: Map<String, String>,
        rawMerchant: String,
        rawBody: String = "",
    ): String? {
        if (merchantCategories.isEmpty()) return null
        val trimmed = rawMerchant.trim()
        if (trimmed.isNotEmpty()) {
            merchantCategories[trimmed]?.let { return it }
        }
        val canonical = canonicalize(trimmed, rawBody)
        if (canonical.isNotEmpty()) {
            merchantCategories[canonical]?.let { return it }
            merchantCategories.entries.firstOrNull { (k, _) ->
                canonicalize(k).equals(canonical, ignoreCase = true)
            }?.value?.let { return it }
        }
        return null
    }
}
