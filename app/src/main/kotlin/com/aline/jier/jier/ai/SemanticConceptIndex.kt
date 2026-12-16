package com.aline.jier.jier.ai

import com.aline.jier.jier.engine.MerchantCanonicalizer
import com.aline.jier.jier.model.LedgerEntry
import kotlin.math.sqrt

/**
 * 生活消费常识与语义联想图谱。
 *
 * 用于打通「口语描述 / 品类问法」（如“汉堡店”“喝咖啡”“坐地铁”“寄快递”“买药”）
 * 与「真实账本商户/标题」（如“麦当劳”“瑞幸”“MTR”“顺丰”“万宁”）之间的语义断层。
 * 既作为本地模糊检索引擎的常识底座，也为 Gemma 4 本地 AI 大脑提供高质量推理上下文。
 */
object SemanticConceptIndex {

    data class ConceptCluster(
        val name: String,
        val categoryId: String,
        val triggers: List<String>,
        val aliases: List<String>,
        val allowCategoryFallback: Boolean = false,
    ) {
        val allTerms: List<String> by lazy { (triggers + aliases).distinct() }
    }

    val clusters: List<ConceptCluster> = listOf(
        ConceptCluster(
            name = "汉堡/西式快餐",
            categoryId = "food",
            triggers = listOf("汉堡", "堡", "炸鸡", "薯条", "鸡腿", "鸡块", "西式快餐", "洋快餐", "快餐", "比萨", "披萨", "三明治"),
            aliases = listOf(
                "麦当劳", "麥當勞", "mcdonald", "mcd", "金拱门",
                "肯德基", "kfc", "汉堡王", "burger king",
                "塔斯汀", "华莱士", "德克士", "shake shack", "five guys",
                "popeyes", "赛百味", "subway", "必胜客", "pizza hut", "萨莉亚", "达美乐", "dominos",
            ),
        ),
        ConceptCluster(
            name = "咖啡/现磨饮品",
            categoryId = "food",
            triggers = listOf("咖啡", "美式", "拿铁", "卡布奇诺", "摩卡", "澳白", "生椰", "espresso", "latte", "coffee", "提神"),
            aliases = listOf(
                "星巴克", "starbucks", "瑞幸", "luckin", "库迪", "cotti",
                "manner", "m stand", "seesaw", "tims", "tim hortons",
                "lavazza", "arabica", "pacific coffee", "太平洋咖啡", "costa", "peet", "皮爷", "blue bottle",
            ),
        ),
        ConceptCluster(
            name = "奶茶/茶饮甜品",
            categoryId = "food",
            triggers = listOf("奶茶", "果茶", "柠檬茶", "冰淇淋", "甜品", "蛋糕", "面包", "烘焙", "喝东西", "饮品"),
            aliases = listOf(
                "喜茶", "heytea", "奈雪", "霸王茶姬", "茶百道", "古茗", "蜜雪冰城",
                "一点点", "coco", "都可", "沪上阿姨", "茶颜悦色", "书亦烧仙草",
                "林香柠", "茉莉奶白", "乐乐茶", "好利来", "鲍师傅", "dq", "哈根达斯", "美心西饼", "圣安娜",
            ),
        ),
        ConceptCluster(
            name = "火锅/烤肉/聚餐",
            categoryId = "food",
            triggers = listOf("火锅", "烤肉", "烧烤", "串串", "烤鱼", "酸菜鱼", "聚餐", "夜宵", "宵夜"),
            aliases = listOf(
                "海底捞", "巴奴", "呷哺", "凑凑", "太二", "半天妖", "木屋烧烤",
                "丰茂", "左庭右院", "八合里", "西塔老太太", "费大厨", "绿茶", "外婆家",
            ),
        ),
        ConceptCluster(
            name = "港式茶餐厅/粉面饭",
            categoryId = "food",
            triggers = listOf("茶餐厅", "茶餐廳", "早茶", "点心", "烧腊", "烧味", "饭", "午餐", "午饭", "晚饭", "早餐", "宵夜"),
            aliases = listOf(
                "大家乐", "大家樂", "大快活", "太兴", "太興", "翠华", "翠華", "敏华", "敏華",
                "谭仔", "譚仔", "三哥", "稻香", "点都德", "陶陶居", "真功夫", "老乡鸡", "沙县", "兰州拉面", "和府捞面", "遇見小麵", "遇见小面",
            ),
        ),
        ConceptCluster(
            name = "日料/韩餐/亚洲料理",
            categoryId = "food",
            triggers = listOf("日料", "寿司", "刺身", "拉面", "烤鳗鱼", "韩餐", "石锅拌饭", "部队锅"),
            aliases = listOf(
                "寿司郎", "壽司郎", "元气寿司", "爭鮮", "争鲜", "吉野家", "食其家",
                "sukiya", "一兰", "味千", "滨寿司", "丸龟制面",
            ),
        ),
        ConceptCluster(
            name = "外卖/跑腿订餐",
            categoryId = "food",
            triggers = listOf("外卖", "外賣", "订餐", "跑腿", "宵夜"),
            aliases = listOf("美团", "美團", "饿了么", "keeta", "foodpanda", "deliveroo", "闪送", "达达"),
        ),
        ConceptCluster(
            name = "超市/便利店/买菜",
            categoryId = "shopping",
            triggers = listOf("超市", "便利店", "买菜", "菜市场", "生鲜", "零食", "日用品", "水果"),
            aliases = listOf(
                "盒马", "山姆", "sam", "开市客", "costco", "叮咚买菜", "朴朴", "小象超市",
                "永辉", "华润万家", "沃尔玛", "百佳", "parknshop", "惠康", "wellcome",
                "7-eleven", "7eleven", "711", "全家", "familymart", "罗森", "lawson", "circle k", "ok便利店", "百果园",
            ),
        ),
        ConceptCluster(
            name = "打车/网约车/的士",
            categoryId = "mobility",
            triggers = listOf("打车", "打的", "网约车", "出租车", "专车", "快车", "叫车", "的士", "客运", "巡游车"),
            aliases = listOf("滴滴", "高德", "曹操", "t3", "如祺", "花小猪", "嘀嗒", "uber", "grab", "hk taxi", "flytaxi"),
            allowCategoryFallback = true,
        ),
        ConceptCluster(
            name = "地铁/公交/铁路通勤",
            categoryId = "mobility",
            triggers = listOf("地铁", "地鐵", "公交", "巴士", "轻轨", "通勤", "坐车", "高铁", "火车", "乘车码"),
            aliases = listOf(
                "港铁", "港鐵", "mtr", "八达通", "八達通", "octopus", "九巴", "kmb", "城巴", "citybus",
                "羊城通", "深圳通", "一卡通", "12306", "铁路", "中国铁路", "通卡",
            ),
        ),
        ConceptCluster(
            name = "加油/充电/停车养车",
            categoryId = "mobility",
            triggers = listOf("加油", "油费", "充电", "充电桩", "停车", "高速", "过路费", "洗车", "违章"),
            aliases = listOf("中石化", "中石油", "壳牌", "shell", "特来电", "星星充电", "特斯拉", "tesla", "蔚来", "小鹏", "etc", "捷顺"),
        ),
        ConceptCluster(
            name = "酒店/机票/旅行出游",
            categoryId = "travel",
            triggers = listOf("酒店", "住宿", "民宿", "宾馆", "机票", "航班", "旅游", "旅行", "景区", "门票"),
            aliases = listOf(
                "携程", "去哪儿", "飞猪", "同程", "agoda", "booking", "airbnb", "途家",
                "亚朵", "全季", "汉庭", "如家", "维也纳", "希尔顿", "万豪", "国泰", "cathay", "国航", "南航", "东航", "香港快运", "hk express",
            ),
        ),
        ConceptCluster(
            name = "电影/演出/线下娱乐",
            categoryId = "entertainment",
            triggers = listOf("电影", "电影票", "看电影", "影院", "演出", "演唱会", "门票", "ktv", "密室", "剧本杀"),
            aliases = listOf("猫眼", "淘票票", "万达影城", "cgv", "英皇戏院", "百老汇", "mcl", "大麦", "纷玩岛", "秀动"),
        ),
        ConceptCluster(
            name = "游戏/影音/数码会员",
            categoryId = "digital",
            triggers = listOf("游戏", "充值", "点券", "会员", "订阅", "包月", "云盘", "云存储", "梯子", "ai会员", "软件"),
            aliases = listOf(
                "steam", "任天堂", "nintendo", "switch", "playstation", "psn", "xbox",
                "腾讯游戏", "网易游戏", "bilibili", "b站", "哔哩哔哩",
                "icloud", "apple", "app store", "google", "chatgpt", "openai", "claude",
                "spotify", "netflix", "youtube", "腾讯视频", "爱奇艺", "优酷", "芒果", "qq音乐", "网易云", "百度网盘", "夸克",
            ),
        ),
        ConceptCluster(
            name = "买药/看病/健康体检",
            categoryId = "health",
            triggers = listOf("买药", "药店", "药房", "看病", "医院", "挂号", "诊所", "体检", "牙科", "看牙", "配镜", "隐形眼镜"),
            aliases = listOf(
                "万宁", "萬寧", "mannings", "屈臣氏", "watsons", "海王星辰", "大参林", "益丰", "老百姓大药房",
                "叮当快药", "美团买药", "京东健康", "美年", "爱康", "协和", "华西",
            ),
        ),
        ConceptCluster(
            name = "水电煤气/话费/房租物业",
            categoryId = "housing",
            triggers = listOf("水费", "电费", "燃气", "煤气", "房租", "租金", "物业", "管理费", "话费", "流量", "宽带", "充话费"),
            aliases = listOf(
                "国家电网", "南方电网", "中电", "clp", "港灯", "hke", "香港中华煤气", "towngas",
                "中国移动", "中国联通", "中国电信", "cmhk", "csl", "1010", "3hk", "smarktone", "网上行", "netvigator",
            ),
        ),
        ConceptCluster(
            name = "快递/寄件/物流",
            categoryId = "daily",
            triggers = listOf("快递", "寄件", "运费", "邮费", "包裹", "取件"),
            aliases = listOf("顺丰", "順豐", "sf", "丰巢", "菜鸟", "中通", "圆通", "申通", "韵达", "极兔", "ems", "lalamove", "货拉拉"),
        ),
        ConceptCluster(
            name = "网购/电商平台",
            categoryId = "shopping",
            triggers = listOf("网购", "电商", "剁手", "快递购物", "买衣服", "买鞋", "买数码"),
            aliases = listOf("淘宝", "天猫", "京东", "拼多多", "闲鱼", "得物", "唯品会", "amazon", "亚马逊", "hktvmall", "抖音", "小红书"),
        ),
        ConceptCluster(
            name = "数码配件/3C周边",
            categoryId = "digital",
            triggers = listOf(
                "手机配件", "数码配件", "配件", "手机壳", "保护壳", "钢化膜", "贴膜",
                "充电器", "充电头", "数据线", "充电线", "充电宝", "移动电源", "耳机", "蓝牙耳机",
                "鼠标", "键盘", "拓展坞", "内存卡", "u盘", "硬盘", "修手机", "修电脑",
            ),
            aliases = listOf(
                "绿联", "ugreen", "安克", "anker", "倍思", "baseus", "品胜", "图拉斯", "torras",
                "闪魔", "罗马仕", "紫米", "贝尔金", "belkin", "罗技", "logitech", "数码配件店", "数码专营",
            ),
        ),
        ConceptCluster(
            name = "宠物/养猫养狗",
            categoryId = "pets",
            triggers = listOf(
                "宠物", "猫", "狗", "猫粮", "狗粮", "猫砂", "猫条", "罐头", "主子", "毛孩子",
                "喵星人", "汪星人", "铲屎", "逗猫", "绝育", "驱虫", "疫苗", "洗护", "宠物用品",
            ),
            aliases = listOf("瑞鹏", "瑞派", "宠物医院", "皇家", "渴望", "爱肯拿", "波奇", "pidan", "麦富迪"),
        ),
        ConceptCluster(
            name = "鲜花/礼物/人情往来",
            categoryId = "family",
            triggers = listOf("鲜花", "买花", "花束", "礼物", "礼品", "红包", "随礼", "份子钱", "孝敬", "爸妈", "父母"),
            aliases = listOf("花点时间", "野兽派", "roseonly", "花店", "礼品店"),
        ),
        ConceptCluster(
            name = "理发/美容/个人护理",
            categoryId = "daily",
            triggers = listOf("理发", "剪头发", "剪头", "洗头", "烫发", "染发", "美容", "护肤", "美甲", "spa"),
            aliases = listOf("木北", "文峰", "qb house", "丝芙兰", "sephora", "sasa", "莎莎"),
        ),
        ConceptCluster(
            name = "健身/运动",
            categoryId = "fitness",
            triggers = listOf("健身", "锻炼", "游泳", "瑜伽", "球馆", "羽毛球", "网球", "私教", "跑步"),
            aliases = listOf("迪卡侬", "decathlon", "keep", "24/7 fitness", "pure", "anytime fitness", "舒适堡", "乐刻", "超级猩猩"),
        ),
        ConceptCluster(
            name = "学习/书店/考试培训",
            categoryId = "education",
            triggers = listOf("书店", "买书", "书籍", "课程", "网课", "学费", "考试", "报名费", "培训", "文具"),
            aliases = listOf("诚品", "誠品", "三联", "商务印书馆", "中华书局", "西西弗", "当当", "得到", "coursera", "udemy", "多邻国"),
        ),
    )

    /** 找出文本触及的所有语义生活消费聚类（既看概念词，也看品牌别名）。 */
    fun matchClusters(text: String): List<ConceptCluster> {
        val lower = text.lowercase()
        if (lower.isBlank()) return emptyList()
        return clusters.filter { cluster ->
            cluster.allTerms.any { term -> lower.contains(term.lowercase()) }
        }
    }

    /** 将用户的口语/品类问法扩展为所有同义词、常见品牌与关联词。 */
    fun expandTerms(text: String): Set<String> {
        val matched = matchClusters(text)
        return matched.flatMap { it.allTerms }.toSet()
    }

    /** 为一条真实账单标出它所属的常识标签（供 LLM 实时摘要理解，如“麦当劳”→“汉堡/西式快餐”）。 */
    fun conceptTagsForEntry(entry: LedgerEntry): List<String> {
        val hay = "${entry.merchant} ${entry.title} ${entry.note} ${entry.tags.joinToString(" ")}".lowercase()
        return clusters
            .filter { c -> c.allTerms.any { term -> hay.contains(term.lowercase()) } }
            .map { it.name }
            .distinct()
            .take(2)
    }

    private val categoryIdsIndex: List<String> by lazy {
        clusters.map { it.categoryId }.distinct()
    }

    val embeddingDimension: Int
        get() = clusters.size + categoryIdsIndex.size

    /**
     * 将自然语言问句或账本条目映射到 L2 归一化的稠密消费概念嵌入向量空间：
     * - 前 [clusters.size] 维表征细粒度消费场景聚类激活强度（餐饮子品类严格正交隔离，防止汉堡/咖啡/日料串味）；
     * - 后 [categoryIdsIndex.size] 维仅在标记了 [ConceptCluster.allowCategoryFallback] 且条目未归属其他互斥聚类时做分类兜底对齐。
     */
    fun embedText(text: String, fallbackCategoryId: String? = null): DoubleArray {
        val vec = DoubleArray(embeddingDimension)
        val lower = text.lowercase().trim()
        if (lower.isEmpty() && fallbackCategoryId.isNullOrBlank()) return vec

        var anyClusterHit = false
        clusters.forEachIndexed { idx, cluster ->
            var activation = 0.0
            for (trigger in cluster.triggers) {
                val t = trigger.lowercase()
                if (lower.contains(t)) {
                    activation = maxOf(activation, if (t.length >= 2) 1.0 else 0.88)
                }
            }
            for (alias in cluster.aliases) {
                val a = alias.lowercase()
                if (lower.contains(a)) {
                    activation = maxOf(activation, 1.0)
                }
            }
            if (activation > 0.0) {
                anyClusterHit = true
                vec[idx] += activation
                if (cluster.allowCategoryFallback) {
                    val catDim = categoryIdsIndex.indexOf(cluster.categoryId)
                    if (catDim >= 0) {
                        vec[clusters.size + catDim] = maxOf(vec[clusters.size + catDim], activation * 0.68)
                    }
                }
            }
        }

        // Only populate fallback category dimension when entry has no specific conflicting cluster
        if (!anyClusterHit && !fallbackCategoryId.isNullOrBlank()) {
            val catDim = categoryIdsIndex.indexOf(fallbackCategoryId)
            if (catDim >= 0) {
                vec[clusters.size + catDim] = 0.85
            }
        }

        val norm = sqrt(vec.sumOf { it * it })
        if (norm > 1e-9) {
            for (i in vec.indices) vec[i] /= norm
        }
        return vec
    }

    fun embedEntry(entry: LedgerEntry): DoubleArray {
        val canonicalMerchant = MerchantCanonicalizer.groupKey(entry)
        val composite = listOf(
            entry.title,
            entry.merchant,
            canonicalMerchant,
            entry.counterpartyName,
            entry.note,
            entry.tags.joinToString(" "),
        ).joinToString(" ")
        return embedText(composite, fallbackCategoryId = entry.categoryId)
    }

    fun denseCosine(a: DoubleArray, b: DoubleArray): Double {
        if (a.size != b.size || a.isEmpty()) return 0.0
        var dot = 0.0
        var hasA = false
        var hasB = false
        for (i in a.indices) {
            if (a[i] != 0.0) hasA = true
            if (b[i] != 0.0) hasB = true
            dot += a[i] * b[i]
        }
        return if (hasA && hasB) dot.coerceIn(0.0, 1.0) else 0.0
    }

    /** 计算某条账单与用户查询在常识语义层面的相关分（严格防止同属餐饮的汉堡/咖啡/日料互相串扰）。 */
    fun semanticMatchScore(entry: LedgerEntry, matchedClusters: List<ConceptCluster>): Double {
        if (matchedClusters.isEmpty()) return 0.0
        val canonicalMerchant = MerchantCanonicalizer.groupKey(entry)
        val hay = "${entry.merchant} $canonicalMerchant ${entry.title} ${entry.counterpartyName} ${entry.note} ${entry.tags.joinToString(" ")}".lowercase()
        val entryClusters = matchClusters(hay)
        var best = 0.0
        for (cluster in matchedClusters) {
            val hitTerm = cluster.allTerms.any { term -> hay.contains(term.lowercase()) }
            if (hitTerm) {
                best = maxOf(best, 2.2)
            } else if (cluster.allowCategoryFallback && entryClusters.isEmpty() && entry.categoryId == cluster.categoryId) {
                best = maxOf(best, 1.35)
            }
        }
        return best
    }
}
