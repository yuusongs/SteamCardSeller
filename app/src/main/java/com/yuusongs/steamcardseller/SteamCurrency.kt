package com.yuusongs.steamcardseller

/**
 * Steam 货币编号与地区、符号的对照表。
 *
 * 编号取自 Steam 官方 `Currency` 枚举（aiosteampy 逐字对齐 Steam 客户端）：
 * 1 = USD、3 = EUR、8 = JPY、18 = UAH、23 = CNY、29 = HKD …
 *
 * 这张表**只用于兜底显示**：正常情况下货币编号与地区由
 * `QueryUserBillingInfo` 直接返回，符号则直接取 Steam 价格字符串里的原样字符。
 * 表里的符号只为「拿不到服务端信息时」提供一个合理的默认值，
 * 绝不用于覆盖服务端给出的真实值。
 *
 * 注意符号极端容易撞车：
 * - ¥：人民币、日元都用；
 * - $：美元、港币、加元、澳元、新西兰元、新加坡元、墨西哥比索、新台币都用；
 * - ₩ 韩元、₴ 乌克兰格里夫纳、₽ 卢布、₹ 印度卢比、฿ 泰铢。
 * 所以显示时**优先使用 Steam 原始字符串里的符号**（例如 "HK$ 1.50"），
 * 只有完全拿不到时才退回本表的默认符号。
 */
object SteamCurrency {

    private data class Entry(
        val id: Int,
        val code: String,
        val symbol: String,
        val label: String,
        /** 该货币下的默认地区码，用于 country 参数。 */
        val defaultCountry: String
    )

    private val entries = listOf(
        Entry(1, "USD", "$", "美元", "US"),
        Entry(2, "GBP", "£", "英镑", "GB"),
        Entry(3, "EUR", "€", "欧元", "DE"),
        Entry(4, "CHF", "CHF", "瑞士法郎", "CH"),
        Entry(5, "RUB", "₽", "俄罗斯卢布", "RU"),
        Entry(6, "PLN", "zł", "波兰兹罗提", "PL"),
        Entry(7, "BRL", "R$", "巴西雷亚尔", "BR"),
        Entry(8, "JPY", "¥", "日元", "JP"),
        Entry(9, "NOK", "kr", "挪威克朗", "NO"),
        Entry(10, "IDR", "Rp", "印尼盾", "ID"),
        Entry(11, "MYR", "RM", "马来西亚林吉特", "MY"),
        Entry(12, "PHP", "₱", "菲律宾比索", "PH"),
        Entry(13, "SGD", "S$", "新加坡元", "SG"),
        Entry(14, "THB", "฿", "泰铢", "TH"),
        Entry(15, "VND", "₫", "越南盾", "VN"),
        Entry(16, "KRW", "₩", "韩元", "KR"),
        Entry(17, "TRY", "₺", "土耳其里拉", "TR"),
        Entry(18, "UAH", "₴", "乌克兰格里夫纳", "UA"),
        Entry(19, "MXN", "Mex$", "墨西哥比索", "MX"),
        Entry(20, "CAD", "CDN$", "加元", "CA"),
        Entry(21, "AUD", "A$", "澳元", "AU"),
        Entry(22, "NZD", "NZ$", "新西兰元", "NZ"),
        Entry(23, "CNY", "¥", "人民币", "CN"),
        Entry(24, "INR", "₹", "印度卢比", "IN"),
        Entry(25, "CLP", "CLP$", "智利比索", "CL"),
        Entry(26, "PEN", "S/", "秘鲁索尔", "PE"),
        Entry(27, "COP", "COL$", "哥伦比亚比索", "CO"),
        Entry(28, "ZAR", "R", "南非兰特", "ZA"),
        Entry(29, "HKD", "HK$", "港币", "HK"),
        Entry(30, "TWD", "NT$", "新台币", "TW"),
        Entry(31, "SAR", "SR", "沙特里亚尔", "SA"),
        Entry(32, "AED", "AED", "阿联酋迪拉姆", "AE"),
        Entry(33, "SEK", "kr", "瑞典克朗", "SE"),
        Entry(34, "ARS", "ARS$", "阿根廷比索", "AR"),
        Entry(35, "ILS", "₪", "以色列新谢克尔", "IL"),
        Entry(36, "BYN", "Br", "白俄罗斯卢布", "BY"),
        Entry(37, "KZT", "₸", "哈萨克斯坦坚戈", "KZ"),
        Entry(38, "KWD", "KD", "科威特第纳尔", "KW"),
        Entry(39, "QAR", "QR", "卡塔尔里亚尔", "QA"),
        Entry(40, "CRC", "₡", "哥斯达黎加科朗", "CR"),
        Entry(41, "UYU", "\$U", "乌拉圭比索", "UY"),
        Entry(42, "BGN", "лв", "保加利亚列弗", "BG"),
        Entry(43, "HRK", "kn", "克罗地亚库纳", "HR"),
        Entry(44, "CZK", "Kč", "捷克克朗", "CZ"),
        Entry(45, "DKK", "kr", "丹麦克朗", "DK"),
        Entry(46, "HUF", "Ft", "匈牙利福林", "HU"),
        Entry(47, "RON", "lei", "罗马尼亚列伊", "RO")
    )

    private val byId = entries.associateBy { it.id }
    private val byCode = entries.associateBy { it.code }

    fun knownSymbol(currencyId: Int): String? = byId[currencyId]?.symbol

    fun knownCountry(currencyId: Int): String = byId[currencyId]?.defaultCountry ?: ""

    fun knownLabel(currencyId: Int, country: String): String {
        val e = byId[currencyId] ?: return country
        return "${regionName(country)}（${e.symbol}）"
    }

    /** 由货币编号构造 CurrencyInfo。 */
    fun of(currencyId: Int, country: String = ""): CurrencyInfo? {
        val e = byId[currencyId] ?: return null
        val cc = country.ifBlank { e.defaultCountry }
        return CurrencyInfo(
            currencyId = e.id,
            countryCode = cc,
            symbol = e.symbol,
            label = "${regionName(cc)}（${e.symbol}）"
        )
    }

    /**
     * 由价格字符串里的符号反推货币。
     *
     * 符号会撞车（¥ 有人民币和日元，$ 有一堆），无法唯一确定，
     * 所以这里只给出「符号正确、编号与地区取最常见的一种」的结果，
     * 并在调用处记录日志说明这是推断值。
     */
    fun guessFromSymbol(symbol: String): Triple<Int, String, String> {
        val s = symbol.trim()
        val e = when {
            s.contains("HK$") -> byCode["HKD"]
            s.contains("NT$") -> byCode["TWD"]
            s.contains("S$") -> byCode["SGD"]
            s.contains("A$") -> byCode["AUD"]
            s.contains("NZ$") -> byCode["NZD"]
            s.contains("CDN$") || s.contains("C$") -> byCode["CAD"]
            s.contains("Mex$") -> byCode["MXN"]
            s.contains("R$") -> byCode["BRL"]
            s == "¥" || s == "￥" -> byCode["CNY"]
            s == "€" -> byCode["EUR"]
            s == "£" -> byCode["GBP"]
            s == "₩" -> byCode["KRW"]
            s == "₴" -> byCode["UAH"]
            s == "₽" -> byCode["RUB"]
            s == "₹" -> byCode["INR"]
            s == "฿" -> byCode["THB"]
            s == "₺" -> byCode["TRY"]
            s == "₪" -> byCode["ILS"]
            s == "₱" -> byCode["PHP"]
            s.contains("$") -> byCode["USD"]
            else -> null
        } ?: byCode["CNY"]!!
        return Triple(e.id, e.defaultCountry, "${regionName(e.defaultCountry)}（${e.symbol}）")
    }

    /**
     * 地区码 → 中文地区名。
     *
     * 只覆盖 Steam 上常见的地区；未知地区原样返回地区码，
     * 宁可显示 `UA` 也不编造一个可能出错的中文名。
     */
    fun regionName(code: String): String = when (code.uppercase()) {
        "CN" -> "中国（大陆）"
        "HK" -> "中国香港"
        "TW" -> "中国台湾"
        "MO" -> "中国澳门"
        "JP" -> "日本"
        "KR" -> "韩国"
        "SG" -> "新加坡"
        "MY" -> "马来西亚"
        "TH" -> "泰国"
        "ID" -> "印度尼西亚"
        "PH" -> "菲律宾"
        "VN" -> "越南"
        "IN" -> "印度"
        "US" -> "美国"
        "CA" -> "加拿大"
        "MX" -> "墨西哥"
        "BR" -> "巴西"
        "AR" -> "阿根廷"
        "CL" -> "智利"
        "CO" -> "哥伦比亚"
        "PE" -> "秘鲁"
        "UY" -> "乌拉圭"
        "CR" -> "哥斯达黎加"
        "GB" -> "英国"
        "DE" -> "德国"
        "FR" -> "法国"
        "IT" -> "意大利"
        "ES" -> "西班牙"
        "NL" -> "荷兰"
        "BE" -> "比利时"
        "AT" -> "奥地利"
        "CH" -> "瑞士"
        "SE" -> "瑞典"
        "NO" -> "挪威"
        "DK" -> "丹麦"
        "FI" -> "芬兰"
        "PL" -> "波兰"
        "CZ" -> "捷克"
        "HU" -> "匈牙利"
        "RO" -> "罗马尼亚"
        "BG" -> "保加利亚"
        "HR" -> "克罗地亚"
        "RU" -> "俄罗斯"
        "UA" -> "乌克兰"
        "BY" -> "白俄罗斯"
        "KZ" -> "哈萨克斯坦"
        "TR" -> "土耳其"
        "IL" -> "以色列"
        "SA" -> "沙特阿拉伯"
        "AE" -> "阿联酋"
        "QA" -> "卡塔尔"
        "KW" -> "科威特"
        "ZA" -> "南非"
        "AU" -> "澳大利亚"
        "NZ" -> "新西兰"
        else -> code.uppercase()
    }
}
