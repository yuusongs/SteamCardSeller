package com.yuusongs.steamcardseller

import org.json.JSONObject

/**
 * Steam 社区市场的价格与手续费规则。
 *
 * 全部对齐 Steam 官方前端 economy_common.js / marketselldialog.js 的实现：
 *
 * - ToValidMarketPrice：价格下限取钱包的 wallet_market_minimum，人民币为 7 分；
 * - CalculateFee：按卖家实收计算费率，各自向下取整，且各自不低于钱包下限；
 * - 买家支付总价 = 卖家实收 + Steam 费 + 发行商费；
 * - sellitem 接口的 price 参数语义是「卖家实收」，不是买家支付总价。
 *
 * 关键点：手续费下限不是 1 分而是钱包下限。人民币钱包 2025-12-05 之后
 * wallet_market_minimum 为 7 分，早先按 1 分算会导致应用显示的挂出价
 * 与 Steam 确认页对不上（实收 18 分时，应用算出买家付 20 分，
 * Steam 实际按 18 + 7 + 7 = 32 分收）。
 */
data class WalletInfo(
    /** wallet_market_minimum：单件价格与单笔手续费的最低金额（分）。 */
    val marketMinimum: Int,
    /** wallet_currency_increment：价格最小变动单位（分）。 */
    val currencyIncrement: Int,
    /** Steam 平台手续费率。 */
    val steamFeeRate: Double,
    /** 发行商（游戏）手续费率。 */
    val publisherFeeRate: Double,
    /** 手续费封顶金额（分）；0 表示不封顶。 */
    val feeCap: Int = 0
) {
    companion object {
        /**
         * 人民币钱包的默认值。
         *
         * 拉不到钱包信息时用它兜底：用户多数是人民币钱包，
         * 用错的下限会让显示价与 Steam 确认页对不上。
         */
        val CNY = WalletInfo(
            marketMinimum = 7,
            currencyIncrement = 1,
            steamFeeRate = 0.05,
            publisherFeeRate = 0.10
        )
    }
}

/**
 * 当前账号的货币与地区。
 *
 * 价格不能假设是人民币：
 * - 不同地区币种不同，符号还常撞车（人民币/日元都是 ¥，美元/港币/加元/新加坡元都是 $）；
 * - 同一张卡在不同币种下的价格数字完全不同，走势图纵轴也跟着变；
 * - Steam 的请求参数拜 country / currency 两个参数决定拿哪一套数据。
 *
 * 因此这里记住「登录后从服务端拉到的真实值」，所有请求与显示都读这一份，
 * 不再在代码里写死 CN 与人民币符号。
 */
data class CurrencyInfo(
    /** Steam 的货币编号，用于 priceoverview / pricehistory 的 currency 参数。 */
    val currencyId: Int,
    /** ISO 地区码，用于 country 参数，例如 CN / HK / UA。 */
    val countryCode: String,
    /** 显示用符号，直接取自 Steam 返回的字符串，例如 ¥、HK$、€、₴。 */
    val symbol: String,
    /** 地区与币种的中文名，用于界面展示。 */
    val label: String
) {
    companion object {
        /** 默认值：人民币 / 中国区。只在拉取失败时兜底。 */
        val CNY = CurrencyInfo(
            currencyId = 23,
            countryCode = "CN",
            symbol = "¥",
            label = "中国（大陆）"
        )

        /**
         * 从 Steam 返回的价格字符串里取出货币符号。
         *
         * 例如 "HK$ 1.50" → "HK$"，"¥ 0.41" → "¥"，"0,05€" → "€"。
         * 取不到时退回默认符号，绝不编造一个。
         */
        fun symbolFromPriceText(text: String): String? {
            val t = text.trim()
            if (t.isEmpty()) return null
            // 前缀式（"¥ 0.41"、"HK$ 1.50"）取第一个数字之前的部分
            val firstDigit = t.indexOfFirst { it.isDigit() }
            if (firstDigit > 0) {
                val prefix = t.substring(0, firstDigit).trim()
                if (prefix.isNotEmpty()) return prefix
            }
            // 后缀式（"0,05€"）取最后一段非数字
            val lastDigit = t.indexOfLast { it.isDigit() }
            if (lastDigit >= 0 && lastDigit < t.lastIndex) {
                val suffix = t.substring(lastDigit + 1).trim()
                if (suffix.isNotEmpty()) return suffix
            }
            return null
        }
    }
}

/**
 * 当前生效的货币与地区。
 *
 * 登录后由 SteamApi.fetchPricingConfig() 从 QueryUserBillingInfo 取真实值覆盖；
 * 拉取失败时才退回人民币默认值，并在诊断日志里说明，
 * 避免非人民币账号被静默按人民币计算。
 */
object Currency {
    @Volatile
    var current: CurrencyInfo = CurrencyInfo.CNY
        private set

    /** 是否已经拿到过服务端的真实值（false 表示当前是兜底默认值）。 */
    @Volatile
    var resolved: Boolean = false
        private set

    fun update(info: CurrencyInfo) {
        current = info
        resolved = true
    }

    fun reset() {
        current = CurrencyInfo.CNY
        resolved = false
        walletBalanceCents = -1L
    }

    /**
     * 账号钱包余额（分）。
     *
     * 来自 QueryUserBillingInfo 的 wallet_balance，单位与钱包一致。
     * -1 表示尚未取到，界面不显示。每次下拉刷新库存时重取一次，
     * 因为期间可能卖出了卡或充了值，与库存内容无关。
     */
    @Volatile
    var walletBalanceCents: Long = -1L
        private set

    fun updateWalletBalance(cents: Long) {
        walletBalanceCents = cents
    }

    /** 把「分」格式化成带币种符号的字符串，例如 41 → "¥ 0.41"。 */
    fun format(cents: Int): String = format(cents.toLong())

    fun format(cents: Long): String {
        val sign = if (cents < 0) "-" else ""
        val v = kotlin.math.abs(cents)
        return "$sign${current.symbol} ${v / 100}.${(v % 100).toString().padStart(2, '0')}"
    }
}

/**
 * 当前生效的钱包参数。
 *
 * 登录后由 SteamApi.fetchPricingConfig() 拉取真实值覆盖；
 * 拉取失败时保持人民币默认值。
 */
object Pricing {
    @Volatile
    var wallet: WalletInfo = WalletInfo.CNY
        private set

    fun update(wallet: WalletInfo) {
        this.wallet = wallet
    }
}

/**
 * Steam 的 ToValidMarketPrice：把价格夹到钱包允许的区间。
 *
 * 低于下限的价格会被抬到下限，高于下限但不足一个变动单位的会被抬到变动单位。
 */
fun toValidMarketPrice(price: Int, wallet: WalletInfo = Pricing.wallet): Int {
    val floor = wallet.marketMinimum
    val increment = wallet.currencyIncrement
    if (price <= floor) return floor
    if (price <= increment) return increment
    if (increment > 1) {
        val raw = price.toDouble() / increment
        val sign = if (raw < 0) -1.0 else 1.0
        return (sign * Math.floor(Math.abs(raw) + 0.5)).toInt() * increment
    }
    return price
}

/**
 * Steam 的 CalculateFee：按卖家实收算一笔手续费。
 *
 * 向下取整后仍要过一次 toValidMarketPrice，因此手续费不会低于钱包下限。
 */
fun calculateFee(
    base: Int,
    rate: Double,
    wallet: WalletInfo = Pricing.wallet
): Int {
    if (rate <= 0.0) return 0
    val fee = toValidMarketPrice(Math.floor(base * rate).toInt(), wallet)
    // Steam 允许发行商给手续费设封顶：算出来的费用达到封顶值时按封顶收。
    return if (wallet.feeCap > 0 && fee >= wallet.feeCap) wallet.feeCap else fee
}

/**
 * 买家支付总价（分）：卖家实收 + Steam 费 + 发行商费。
 *
 * 这就是 Steam 挂单页与手机确认页显示的「以 ¥X 出售」里的 X。
 */
fun buyerPaysCents(receive: Int, wallet: WalletInfo = Pricing.wallet): Int {
    val base = toValidMarketPrice(receive, wallet)
    return base +
        calculateFee(base, wallet.publisherFeeRate, wallet) +
        calculateFee(base, wallet.steamFeeRate, wallet)
}

/**
 * 买家能付出的最低总价（分）。
 *
 * Steam 客户端的校验规则是「卖家实收 ≥ 下限」且「买家总价 ≥ 3 × 下限」，
 * 低于这个数挂单会被服务端拒绝。
 */
fun minBuyerPriceCents(wallet: WalletInfo = Pricing.wallet): Int = 3 * wallet.marketMinimum

/**
 * 反解卖家实收（分）：返回满足「买家支付总价 ≤ 目标价」的最大实收。
 *
 * 与 Steam 的 GetItemPriceFromTotal 同义，但这里用二分保证「挂出去的价格
 * 永远不会高于用户设定的价」；Steam 自己的实现只迭代三次，可能落在
 * 略高于目标的档位上。
 *
 * 注意目标价低于 Steam 最低总价时会被抬到最低总价——人民币区「抢最低」
 * 在最低价已经是 ¥0.21 时只能挂到并列最低，这是 Steam 的规则限制。
 */
fun receiveCentsForBuyerPrice(
    buyerCents: Int,
    wallet: WalletInfo = Pricing.wallet
): Int {
    val floor = wallet.marketMinimum
    val target = maxOf(buyerCents, minBuyerPriceCents(wallet))
    var low = floor
    var high = target
    var best = floor
    while (low <= high) {
        val mid = (low + high) / 2
        if (buyerPaysCents(mid, wallet) <= target) {
            best = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}

/**
 * 从 Steam 的钱包与费率接口解析参数。
 *
 * wallet_info 来自 QueryUserBillingInfo（需要登录），
 * 费率来自 ajaxfeestructure（公开），两者都拿不到时返回 null 走默认值。
 */
object PricingConfigParser {

    /** 解析 QueryUserBillingInfo 的响应。 */
    fun parseBillingInfo(body: String): WalletInfo? {
        val json = try {
            JSONObject(body)
        } catch (_: Exception) {
            return null
        }
        // 两种响应结构都要认：
        // - GET /market/userbillinginfo：字段直接挂在根上；
        // - market/actions 的 QueryUserBillingInfo：包了一层 data。
        val data = json.optJSONObject("data") ?: json
        val info = data.optJSONObject("wallet_info") ?: data
        val floor = info.optInt("wallet_market_minimum", 0)
        if (floor <= 0) return null
        val increment = info.optInt("wallet_currency_increment", 1).coerceAtLeast(1)
        return WalletInfo(
            marketMinimum = floor,
            currencyIncrement = increment,
            steamFeeRate = info.optString("wallet_fee_percent", "0.05").toDoubleOrNull() ?: 0.05,
            publisherFeeRate = info.optString(
                "wallet_publisher_fee_percent_default",
                "0.10"
            ).toDoubleOrNull() ?: 0.10
        )
    }

    /**
     * 解析 ajaxfeestructure 的响应。
     *
     * 该接口按 appid 返回该应用的实际费率，Steam 允许发行商自定义费率与封顶，
     * 所以这里以接口返回为准，只在字段缺失时退回钱包里的默认值。
     */
    fun parseFeeStructure(body: String, base: WalletInfo): WalletInfo {
        val json = try {
            JSONObject(body)
        } catch (_: Exception) {
            return base
        }
        val steam = json.optJSONObject("steam_fee")
        val publisher = json.optJSONObject("publisher_fee")
        return base.copy(
            steamFeeRate = steam?.optString("fee_rate")?.toDoubleOrNull() ?: base.steamFeeRate,
            publisherFeeRate = publisher?.optString("fee_rate")?.toDoubleOrNull()
                ?: base.publisherFeeRate,
            feeCap = steam?.optString("fee_cap")?.toDoubleOrNull()?.toInt()
                ?: base.feeCap
        )
    }
}
