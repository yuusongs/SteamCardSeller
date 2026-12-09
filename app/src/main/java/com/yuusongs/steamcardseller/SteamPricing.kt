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
        val data = json.optJSONObject("data") ?: return null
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
