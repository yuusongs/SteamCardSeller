package com.yuusongs.steamcardseller

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** Steam 用户公开资料（头像 + 昵称） */
data class SteamProfile(
    val steamId: String,
    val nickname: String,
    val avatarUrl: String,
    /**
     * Steam 在线状态，取自资料页 XML 的 <onlineState>：
     * offline / online / in-game。空串表示没取到（资料私密或请求失败）。
     * 这是 Steam 官方数据，不做本地推测。
     */
    val onlineState: String = "",
    /** Steam 给出的状态文案（<stateMessage>），如「离线」「游戏中」。 */
    val stateMessage: String = ""
) {
    /** 界面展示用的状态文案；取不到时返回空串，由调用方决定是否隐藏。 */
    val displayState: String
        get() = when (onlineState) {
            "offline" -> "离线"
            "online" -> "在线"
            "in-game" -> stateMessage.ifBlank { "游戏中" }
            else -> stateMessage
        }
}

/** 一张可交易集换式卡牌 */
data class CardItem(
    val assetId: String,
    val name: String,
    val hashName: String,
    val amount: Int,
    val isFoil: Boolean,
    val iconUrl: String,
    val gameName: String,
    var lowestCents: Long = -1,
    var medianCents: Long = -1,
    var volume24h: Int = -1,
    var selected: Boolean = true,
    /** 单卡自定义买家挂出价（分）；null 表示跟随普通卡/闪卡自动定价策略 */
    var customBuyerCents: Long? = null,
    /**
     * 价格查询失败的原因。空串表示查询成功或尚未查询。
     *
     * 这几种情况原先都被统一写成「价格获取中…」，用户分不清是网络问题还是
     * 这张卡真的没有报价，也无法判断要不要重试。
     */
    var priceError: String = "",

    /**
     * 本轮上架的结果标记。
     *
     * 上架成功后，Steam 侧还需要确认才真正成交；在确认之前物品仍留在库存里，
     * 刷新库存时它会再次出现。若不留标记，用户看到的就是「上架了 22 张，
     * 列表还是 28 张」，也分不清哪些已经处理过、哪张是新掉落的。
     */
    var sellState: SellState = SellState.NONE
)

/** 上架结果标记，用于排序与列表标识。 */
enum class SellState {
    /** 未处理：新掉落的卡，或因没取到价格等原因被跳过的卡 */
    NONE,

    /** 上架成功，但还没确认（Steam 侧仍显示在库存中） */
    PENDING,

    /** 上架失败 */
    FAILED
}

data class PriceInfo(val lowest: Long?, val median: Long?, val volume: Int)

data class PricePoint(val date: String, val price: Double, val volume: Int)

/**
 * Steam 价格历史的时间格式解析。
 *
 * 接口返回形如 `12月 10 2026 17: +0`：月在前、随后是日、年、时刻，
 * 与常见的中英文日期顺序都不同，直接展示会很别扭，因此统一解析成结构体。
 */
data class SteamDate(val year: Int, val month: Int, val day: Int, val hour: Int) {
    /** 到日：2026/7/6 */
    val dateOnly: String get() = "$year/$month/$day"
    /** 到小时：2026/11/26 4时 */
    val withHour: String get() = "$year/$month/$day ${hour}时"
}

fun parseSteamDate(raw: String): SteamDate {
    // 例：`12月 10 2026 17: +0`，也兼容 `Jul 06 2026 01: +0` 这类英文月份
    val cleaned = raw.trim()
    val parts = cleaned.split(Regex("\\s+"))
    var month = 1
    var day = 1
    var year = 1970
    var hour = 0

    if (parts.isEmpty()) return SteamDate(year, month, day, hour)

    val first = parts[0]
    if (first.contains("月")) {
        month = first.substringBefore("月").toIntOrNull() ?: 1
        day = parts.getOrNull(1)?.toIntOrNull() ?: 1
        year = parts.getOrNull(2)?.toIntOrNull() ?: 1970
    } else {
        // 英文月份缩写
        month = when (first.lowercase()) {
            "jan" -> 1; "feb" -> 2; "mar" -> 3; "apr" -> 4
            "may" -> 5; "jun" -> 6; "jul" -> 7; "aug" -> 8
            "sep" -> 9; "oct" -> 10; "nov" -> 11; "dec" -> 12
            else -> 1
        }
        day = parts.getOrNull(1)?.toIntOrNull() ?: 1
        year = parts.getOrNull(2)?.toIntOrNull() ?: 1970
    }

    // 时刻片段形如 `17:` 或 `17: +0`
    val hourPart = parts.getOrNull(3)?.substringBefore(":") ?: parts.lastOrNull()?.substringBefore(":")
    hour = hourPart?.toIntOrNull() ?: 0

    return SteamDate(year, month, day, hour)
}


/**
 * Steam 社区市场的价格与手续费规则已迁到 SteamPricing.kt，
 * 那里逐字对齐了 Steam 官方前端 economy_common.js 的实现。
 *
 * 注意：手续费下限不是 1 分，而是钱包的 wallet_market_minimum（人民币为 7 分）。
 */

/**
 * 定价模式 → 买家支付价（分）。
 * mode: 0=抢最低(-0.01)  1=跟随最低  2=中位价
 *
 * 目标价会先被抬到 Steam 的最低总价，避免低于下限时挂单被服务端拒绝。
 */
fun buyerPriceCents(item: CardItem, mode: Int): Long {
    val minPrice = minBuyerPriceCents()
    val raw = when (mode) {
        0 -> if (item.lowestCents > minPrice) item.lowestCents - 1 else item.lowestCents
        1 -> item.lowestCents
        else -> if (item.medianCents > 0) item.medianCents else item.lowestCents
    }
    return raw.coerceAtLeast(minPrice.toLong())
}

/**
 * 卖家实收价（分），即 sellitem 的 price 参数。
 * 注意：不是买家付的价格，两者相差 Steam 的 5% + 10% 手续费。
 */
fun receiveCents(item: CardItem, mode: Int): Long =
    receiveCentsForBuyerPrice(buyerPriceCents(item, mode).toInt()).toLong()

/** 单卡自定义价优先，否则使用自动定价策略 */
fun effectiveBuyerCents(item: CardItem, mode: Int): Long =
    item.customBuyerCents ?: buyerPriceCents(item, mode)

/** 单卡自定义价对应的卖家实收价（分） */
fun effectiveReceiveCents(item: CardItem, mode: Int): Long =
    receiveCentsForBuyerPrice(effectiveBuyerCents(item, mode).toInt()).toLong()

class SteamApi(private val cookies: String) {

    companion object {
        private const val UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
        private val STEAM_ID_64 = Regex("^7656119[0-9]{10}$")

        fun isValidSteamId64(steamId: String): Boolean = STEAM_ID_64.matches(steamId)

        /**
         * 浏览器请求头指纹。
         *
         * Steam 会对"不像浏览器"的请求在入口直接返回 HTTP 429，与请求频率无关：
         * 实测同一 IP、同一 URL、连发 10 次，
         * 只带 User-Agent 时 10 次全部 429；补齐下面这套头后 10 次全部 200。
         * 因此这些头不是锦上添花，缺一个都可能被挡在门外，
         * 而且失败表现成"限流"，会让人误以为要放慢速度。
         *
         * 注意：这里**不要**手工设置 Accept-Encoding。
         * OkHttp 只在由它自己添加该头时才会自动解压响应，
         * 手工加上会拿到未解压的二进制乱码——状态码 200、内容却解析不出来，
         * 表现成"返回了非 JSON 响应"。
         */
        private fun applyBrowserHeaders(
            b: Request.Builder,
            accept: String = "application/json, text/javascript, */*; q=0.01"
        ): Request.Builder = b
            .header("User-Agent", UA)
            .header("Accept", accept)
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Sec-Fetch-Dest", "empty")
            .header("Sec-Fetch-Mode", "cors")
            .header("Sec-Fetch-Site", "same-origin")
            .header("Connection", "keep-alive")
    }

    val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private data class HttpRes(
        val code: Int,
        val body: String,
        /** 429 时 Steam 通过 Retry-After 头给出的建议等待秒数；没有该头时为 null。 */
        val retryAfterSec: Long? = null
    )

    private fun getRaw(url: String, referer: String? = null, withCookie: Boolean = true): HttpRes {
        val b = Request.Builder().url(url)
        applyBrowserHeaders(b)
        if (withCookie && cookies.isNotBlank()) b.header("Cookie", cookies)
        referer?.let { b.header("Referer", it) }
        client.newCall(b.build()).execute().use { resp ->
            return HttpRes(resp.code, resp.body?.string() ?: "")
        }
    }

    private fun postRaw(url: String, body: FormBody, referer: String): HttpRes {
        val b = Request.Builder().url(url)
        applyBrowserHeaders(b, accept = "*/*")
        b.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            .header("Cookie", cookies)
            .header("Referer", referer)
            .header("Origin", "https://steamcommunity.com")
            .post(body)
        val req = b.build()
        client.newCall(req).execute().use { resp ->
            return HttpRes(
                resp.code,
                resp.body?.string() ?: "",
                resp.header("Retry-After")?.trim()?.toLongOrNull()
            )
        }
    }

    /**
     * 获取当前账号的 Steam 头像与昵称。
     * 优先走 /profiles/<steamid>/?xml=1（稳定、免 API Key）；
     * 若账号资料为私密导致 XML 缺头像，则自动回退抓带登录 Cookie 的社区主页头部头像。
     */
    fun fetchProfile(steamId: String): SteamProfile {
        if (!isValidSteamId64(steamId)) {
            return SteamProfile(steamId, "Steam 玩家", "")
        }

        var nickname = ""
        var avatar = ""
        var onlineState = ""
        var stateMessage = ""
        try {
            val res = getRaw("https://steamcommunity.com/profiles/$steamId/?xml=1", withCookie = true)
            if (res.code == 200 && !res.body.contains("<error>")) {
                Regex("<steamID><!\\[CDATA\\[(.*?)]]></steamID>").find(res.body)
                    ?.groupValues?.getOrNull(1)?.let { nickname = it.trim() }
                Regex("<avatarFull><!\\[CDATA\\[(.*?)]]></avatarFull>").find(res.body)
                    ?.groupValues?.getOrNull(1)?.let { avatar = it.trim() }
                // 实时在线状态与状态文案同样在这个 XML 里，不需要额外请求。
                Regex("<onlineState>(.*?)</onlineState>").find(res.body)
                    ?.groupValues?.getOrNull(1)?.let { onlineState = it.trim() }
                Regex("<stateMessage><!\\[CDATA\\[(.*?)]]></stateMessage>").find(res.body)
                    ?.groupValues?.getOrNull(1)?.let { stateMessage = it.trim() }
            }
        } catch (_: Exception) {}

        // 兜底：只解析真正的资料页，避免从 Steam 错误页里抓到无关头像。
        if (avatar.isBlank() || nickname.isBlank()) {
            try {
                val res = getRaw("https://steamcommunity.com/profiles/$steamId/", withCookie = true)
                val html = res.body
                val isProfilePage = res.code == 200 &&
                    (html.contains("profile_small_header") || html.contains("playerAvatarAutoSizeEnabled"))
                if (isProfilePage) {
                    if (avatar.isBlank()) {
                        Regex("https://avatars\\.[a-z0-9.-]+\\.steamstatic\\.com/[0-9a-f]+_full\\.jpg")
                            .find(html)?.value?.let { avatar = it }
                    }
                    if (avatar.isBlank()) {
                        Regex("https://avatars\\.[a-z0-9.-]+\\.steamstatic\\.com/[0-9a-f]+_medium\\.jpg")
                            .find(html)?.value?.let { avatar = it }
                    }
                    if (nickname.isBlank()) {
                        Regex("<span class=\"actual_persona_name\">(.*?)</span>")
                            .find(html)?.groupValues?.getOrNull(1)?.let { nickname = it.trim() }
                    }
                }
            } catch (_: Exception) {}
        }

        return SteamProfile(
            steamId = steamId,
            nickname = nickname.ifBlank { "Steam 玩家" },
            avatarUrl = avatar,
            onlineState = onlineState,
            stateMessage = stateMessage
        )
    }

    /**
     * 拉取 753/6 库存（Steam 社区物品），过滤出可交易集换式卡牌，自动分页与限流重试。
     * 注意：Steam 已于 2025 年起限制单页 count <= 1000（传 5000 会返回 HTTP 400 + null），
     * 这里固定用 count=200 + Referer，并完整处理 HTTP 400 / 401 / 403 / 429 状态码。
     */
    fun fetchInventory(steamId: String, onProgress: (String) -> Unit = {}): List<CardItem> {
        if (!isValidSteamId64(steamId)) {
            throw IllegalStateException("SteamID 无效，请退出后重新登录")
        }
        val items = mutableListOf<CardItem>()
        var startAssetId: String? = null
        var page = 0
        val referer = "https://steamcommunity.com/profiles/$steamId/inventory/"

        while (page++ < 40) {
            var url = "https://steamcommunity.com/inventory/$steamId/753/6?l=schinese&count=200"
            if (startAssetId != null) url += "&start_assetid=$startAssetId"

            var res: HttpRes? = null
            // 遇到 HTTP 429（Steam 限流，响应体常为 null）自动退避重试最多 3 次
            var rateAttempts = 0
            var rateWaited = 0
            for (attempt in 1..3) {
                val r = getRaw(url, referer = referer, withCookie = true)
                if (r.code == 429) {
                    val waitSec = attempt * 3
                    rateAttempts++
                    rateWaited += waitSec
                    onProgress("触发 Steam 频率限制，${waitSec} 秒后自动重试（$attempt/3）…")
                    Thread.sleep(waitSec * 1000L)
                    continue
                }
                res = r
                break
            }
            if (rateAttempts > 0) {
                Diagnostics.logRateLimit(
                    endpoint = "拉取库存",
                    attempts = rateAttempts,
                    waitedSec = rateWaited,
                    recovered = res != null
                )
            }
            val finalRes = res ?: throw IllegalStateException(
                "Steam 限制了当前网络的库存请求（HTTP 429），请切换代理节点或等待 1 分钟后再试"
            )

            when (finalRes.code) {
                401 -> throw IllegalStateException("登录状态已失效，请在「我的」页重新登录")
                403 -> throw IllegalStateException("无法访问库存（HTTP 403），请确认 Steam 隐私设置中库存可查看")
                400 -> throw IllegalStateException("库存参数被 Steam 拒绝（HTTP 400），请稍后重试")
                in 500..599 -> throw IllegalStateException("Steam 服务器暂时繁忙（HTTP ${finalRes.code}），请稍后重试")
            }

            val trimmed = finalRes.body.trim()
            if (trimmed.isEmpty() || trimmed == "null") {
                if (page == 1) {
                    // 最常见的成因依次是：没有可用的加速器/代理导致连到了错误的节点、
                    // 出口 IP 被 Steam 暂时限制、以及登录态异常。
                    // 此前只写「IP 被限流」，会把绝大多数「没挂加速器」的用户误导去
                    // 换节点或重新登录，白白折腾。
                    throw IllegalStateException(
                        "无法从 Steam 获取库存数据（HTTP ${finalRes.code}）。" +
                            "请先确认已开启加速器或代理且节点可用；" +
                            "若已开启仍失败，再尝试更换节点，或稍等几分钟后重试"
                    )
                }
                break
            }
            if (!trimmed.startsWith("{")) {
                // 返回了内容但不是 JSON，通常是代理返回了错误页或被中间设备改写。
                // 与「登录失效」无关，不应引导用户重新登录。
                throw IllegalStateException(
                    "Steam 返回的内容无法识别（HTTP ${finalRes.code}）。" +
                        "多为网络链路或加速器节点异常，请检查加速器后重试"
                )
            }

            val json = JSONObject(trimmed)
            if (json.optInt("success", 0) != 1) {
                val err = json.optString("error").ifBlank { "Steam 拒绝了库存请求" }
                throw IllegalStateException(err)
            }

            val descs = json.optJSONArray("descriptions")
            val descMap = HashMap<String, JSONObject>()
            if (descs != null) {
                for (i in 0 until descs.length()) {
                    val d = descs.getJSONObject(i)
                    descMap["${d.optString("classid")}_${d.optString("instanceid")}"] = d
                }
            }

            val assets = json.optJSONArray("assets") ?: break
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val d = descMap["${a.optString("classid")}_${a.optString("instanceid")}"]
                    ?: continue
                if (d.optInt("marketable", 0) != 1) continue
                if (!isTradingCard(d)) continue

                val hashName = d.optString("market_hash_name")
                val type = d.optString("type")
                val foil = hashName.endsWith("(Foil)") || type.contains("Foil", true)
                        || type.contains("闪亮")
                val icon = d.optString("icon_url")
                items.add(
                    CardItem(
                        assetId = a.optString("assetid"),
                        name = d.optString("name"),
                        hashName = hashName,
                        amount = a.optInt("amount", 1),
                        isFoil = foil,
                        iconUrl = if (icon.isBlank()) "" else
                            "https://community.cloudflare.steamstatic.com/economy/image/$icon/128fx128f",
                        gameName = type
                            .replace(" Foil Trading Card", "")
                            .replace(" Trading Card", "")
                            .replace(" 闪亮集换式卡牌", "")
                            .replace(" 集换式卡牌", "")
                            .trim()
                    )
                )
            }
            if (json.optInt("more_items", 0) == 1) {
                startAssetId = json.optString("last_assetid")
                if (startAssetId.isNullOrBlank()) break
                Thread.sleep(600)
            } else {
                break
            }
        }
        return items
    }

    private fun isTradingCard(d: JSONObject): Boolean {
        val type = d.optString("type")
        if (type.contains("Trading Card", true) || type.contains("集换式卡牌")) return true
        val tags = d.optJSONArray("tags") ?: return false
        for (i in 0 until tags.length()) {
            val t = tags.getJSONObject(i)
            if (t.optString("category") == "item_class" &&
                t.optString("internal_name") == "card"
            ) return true
        }
        return false
    }

    /**
     * 拉取 Steam 钱包与费率参数，用于按当前账户的真实规则计算价格。
     *
     * 两处来源：
     * - QueryUserBillingInfo：钱包下限与变动单位，需要登录；
     * - ajaxfeestructure：该应用的实际费率（发行商可自定义费率与封顶），公开可取。
     *
     * 任一失败都不致命：拉不到就用人民币默认值继续。
     */
    fun fetchPricingConfig(appId: Int = 753) {
        var wallet = WalletInfo.CNY
        var currencyResolved = false
        try {
            val body = fetchBillingInfoBody()
            if (body != null) {
                wallet = PricingConfigParser.parseBillingInfo(body) ?: wallet
                currencyResolved = applyCurrencyFromBillingInfo(body)
            }
        } catch (_: Exception) {
            // 拉不到就用默认值
        }
        // 钱包信息里没有币种时，用价格接口自身的返回反推一次：
        // priceoverview 返回的 lowest_price 自带符号，取一张有价的卡即可。
        if (!currencyResolved) {
            currencyResolved = probeCurrencyFromPrice()
        }
        if (!currencyResolved) {
            // 拉取失败时**不重置**已确定的货币与地区：
            // 之前一次成功的结果比人民币默认值更接近真实值，
            // 直接重置会让界面上已经显示的地区突然消失（用户看到的就是这样）。
            // 只有从未取得过（仍是默认值）时才提示一次。
            if (!Currency.resolved) {
                Diagnostics.log("货币与地区 · 未能获取，暂按人民币处理，价格可能与该账号实际币种不符")
            } else {
                Diagnostics.log("货币与地区 · 本次拉取失败，沿用上次结果")
            }
        }
        try {
            val res = getRaw(
                "https://steamcommunity.com/market/ajaxfeestructure/?appid=$appId",
                referer = "https://steamcommunity.com/market/",
                withCookie = false
            )
            if (res.code == 200) {
                wallet = PricingConfigParser.parseFeeStructure(res.body, wallet)
            }
        } catch (_: Exception) {
            // 同上
        }
        Pricing.update(wallet)
    }

    /**
     * 取当前账号的市场账单信息（含地区、货币、钱包余额）。
     *
     * 官方前端这样调用：`fetch('/market/actions', { method: 'POST', body: new FormData()
     * 中放 input_json })`，即 **POST**，`q` 在 query string 上、`input_json` 在表单体里。
     * 之前用 GET 拼 `?q=...&qp=[]` 拿不到数据，地区与钱包因此一直显示不出来；
     * 另一个试过的 `GET /market/userbillinginfo` 实测 404，这个端点并不存在。
     *
     * 这里按官方方式 POST，并保留 GET 与另一个路径作为兜底，
     * 任一成功即返回；响应结构在解析处做兼容。
     */
    private fun fetchBillingInfoBody(): String? {
        // GET 拼接是实际可用的路径（登录有效时返回 200）。放第一位，避免先打一次必然 400 的请求。
        try {
            val res = getRaw(
                "https://steamcommunity.com/market/actions?q=QueryUserBillingInfo&qp=[]",
                referer = "https://steamcommunity.com/market/",
                withCookie = true
            )
            if (res.code == 200 && res.body.trim().startsWith("{")) {
                // 只记来源与状态，不记响应体：里面有账号名等信息，
                // 虽经脱敏，也没必要落盘。
                Diagnostics.log("账单信息 · 获取成功")
                return res.body
            }
            if (res.code == 401 || res.code == 403) {
                // 明确的未认证：不再尝试其它端点，直接上报登录失效。
                onAuthExpired?.invoke()
                Diagnostics.log("账单信息 · 登录状态已失效（HTTP ${res.code}）")
                return null
            }
            Diagnostics.log("账单信息 · 来源 actions(GET) · HTTP ${res.code}")
        } catch (_: Exception) {
            Diagnostics.log("账单信息 · 来源 actions(GET) · 请求异常")
        }

        // 兜底：POST + input_json。目前实测恒为 400，仅作为最后的尝试保留。
        try {
            val form = FormBody.Builder()
                .add("input_json", "{}")
                .build()
            val res = postRaw(
                "https://steamcommunity.com/market/actions?q=QueryUserBillingInfo",
                form,
                "https://steamcommunity.com/market/"
            )
            if (res.code == 200 && res.body.trim().startsWith("{")) {
                Diagnostics.log("账单信息 · 获取成功（POST 兜底）")
                return res.body
            }
            Diagnostics.log("账单信息 · 来源 actions(POST) · HTTP ${res.code}")
        } catch (_: Exception) {
            Diagnostics.log("账单信息 · 来源 actions(POST) · 请求异常")
        }
        return null
    }

    /**
     * 只取地区与货币，供「我的」页更新资料时使用。
     *
     * 与 refreshWalletBalance 的分工：
     * - 本方法只管地区 / 货币，**不写余额**；
     * - refreshWalletBalance 只管余额，不碰地区。
     * 这样「我的」页更新不会顺带把库存页的钱包数字刷掉，
     * 库存页下拉也不会改掉已经确定的地区。
     */
    fun fetchBillingInfoOnly() {
        val body = fetchBillingInfoBody() ?: return
        // 复用地区解析，但先记下余额以免它被写入
        val before = Currency.walletBalanceCents
        val ok = applyCurrencyFromBillingInfo(body)
        Currency.updateWalletBalance(before)
        if (ok) {
            Diagnostics.log("货币与地区 · 更新为 " +
                SteamCurrency.regionName(Currency.current.countryCode) +
                " · 货币编号 ${Currency.current.currencyId}")
        }
    }

    /**
     * 只取钱包余额，用于库存页下拉刷新。
     *
     * 与 fetchPricingConfig 的区别：这里不重新解析货币与费率，
     * 只读 wallet_balance 一项。库存页的刷新需求就是「看看余额变了没」，
     * 顺带改币种或费率既无必要，也可能把已经确定的参数改动掉。
     */
    fun refreshWalletBalance() {
        try {
            val body = fetchBillingInfoBody() ?: return
            val json = JSONObject(body)
            // /market/userbillinginfo 的字段直接挂在根上，
            // 而 market/actions 的响应包了一层 data，两种都兼容。
            val data = json.optJSONObject("data") ?: json
            val info = data.optJSONObject("wallet_info") ?: data
            val raw = info.optString("wallet_balance")
                .ifBlank { info.optString("balance") }
            val cents = raw.toLongOrNull()
            if (cents != null) {
                Currency.updateWalletBalance(cents)
            } else {
                // 余额字段没找到时记录一次，便于对照真实结构定位字段名。
                Diagnostics.log("钱包余额 · 字段缺失 · 响应 $body")
            }
        } catch (_: Exception) {
            // 取不到就保持原值，界面显示上一次的数字而不是清零。
        }
    }

    /**
     * 从 QueryUserBillingInfo 的响应里取出货币与地区。
     *
     * Steam 这里返回的字段比较分散：wallet_currency（货币编号）、
     * wallet_country（地区码，可能缺）。缺地区时按货币编号表反查。
     * 取不到就返回 false，交给价格接口反推。
     */
    private fun applyCurrencyFromBillingInfo(body: String): Boolean {
        val json = try {
            JSONObject(body)
        } catch (_: Exception) {
            return false
        }
        val data = json.optJSONObject("data") ?: json
        val info = data.optJSONObject("wallet_info") ?: data
        // 钱包余额（分）。Steam 以「分」为单位返回字符串，例如 "171" 表示 ¥1.71。
        // 先于货币编号赋值：货币拿不到不代表余额拿不到，两者互不阻塞。
        // 取不到就保持 -1，界面不显示，不猜测一个可能错误的金额。
        val balanceRaw = info.optString("wallet_balance")
            .ifBlank { info.optString("balance") }
        balanceRaw.toLongOrNull()?.let { Currency.updateWalletBalance(it) }

        val currencyId = info.optInt("wallet_currency", 0)
        if (currencyId <= 0) return false

        val country = info.optString("wallet_country")
            .ifBlank { info.optString("country_code") }
            .ifBlank { SteamCurrency.knownCountry(currencyId) }
            .ifBlank { "US" }
        val symbol = SteamCurrency.knownSymbol(currencyId) ?: "¥"
        val label = info.optString("wallet_currency_name")
            .ifBlank { SteamCurrency.knownLabel(currencyId, country) }
        Currency.update(
            CurrencyInfo(
                currencyId = currencyId,
                countryCode = country,
                symbol = symbol,
                label = label
            )
        )
        Diagnostics.log("货币与地区 · $label · $country · 货币编号 $currencyId · 符号 $symbol")
        return true
    }

    /**
     * 用一个已知有价的物品反推当前账号的货币。
     *
     * priceoverview 返回的 lowest_price 自带符号，比如何种货币一目了然；
     * 同时响应里的 success 也能区分是否拿得到价。
     * 用常见且几乎总有成交的 Steam 卡牌作为探针，避免挑到无人问津的物品。
     */
    private fun probeCurrencyFromPrice(): Boolean {
        val probe = "730-Blue Age Printed T-Shirt"
        return try {
            val url = "https://steamcommunity.com/market/priceoverview/" +
                    "?appid=730&market_hash_name=" + URLEncoder.encode(probe, "UTF-8")
            val res = getRaw(url, referer = "https://steamcommunity.com/market/", withCookie = true)
            if (res.code != 200) return false
            val json = JSONObject(res.body)
            val text = json.optString("lowest_price").ifBlank { json.optString("median_price") }
            val symbol = CurrencyInfo.symbolFromPriceText(text) ?: return false
            // 符号相同无法区分货币，仍按默认地区处理，但至少符号是对的。
            val (id, country, label) = SteamCurrency.guessFromSymbol(symbol)
            Currency.update(CurrencyInfo(id, country, symbol, label))
            Diagnostics.log("货币与地区 · 由价格符号推断为 $label（$symbol）")
            true
        } catch (_: Exception) {
            false
        }
    }

    /** 查当前最低挂单价、中位价与 24h 销量（currency=23 人民币） */
    /**
     * 查询单张卡的价格概况。
     *
     * 返回 null 的成因有四种：HTTP 状态非 200、响应不是 JSON、success=false、
     * 以及网络异常。这几种对用户意味着完全不同的处理方式
     * （限流等一会儿就好、真的没这个价格则不必重试），
     * 因此失败原因通过 lastPriceError 带出，供调用方记录与决策。
     */
    var lastPriceError: String = ""

    fun fetchPrice(hashName: String): PriceInfo? {
        lastPriceError = ""
        val url = "https://steamcommunity.com/market/priceoverview/" +
                "?country=${Currency.current.countryCode}&currency=${Currency.current.currencyId}" +
                "&appid=753&market_hash_name=" +
                URLEncoder.encode(hashName, "UTF-8")
        val res = try {
            getRaw(url, referer = "https://steamcommunity.com/market/", withCookie = false)
        } catch (e: Exception) {
            // 具体异常类型对用户没有意义，重要的是「该怎么办」。
            // 连不上、超时、DNS 失败，绝大多数是没开加速器或节点不可用。
            lastPriceError = when (e) {
                is java.net.UnknownHostException,
                is java.net.ConnectException,
                is java.net.SocketTimeoutException,
                is java.io.InterruptedIOException ->
                    "连不上 Steam，请检查加速器或网络"
                is javax.net.ssl.SSLException -> "连接被中断，请检查加速器节点是否稳定"
                else -> "网络异常，请检查加速器或网络"
            }
            Diagnostics.log("价格查询 · 网络异常 · ${e.javaClass.simpleName}")
            return null
        }
        if (res.code != 200) {
            lastPriceError = when {
                res.code == 429 -> "请求过于频繁，稍后再试"
                res.code in 500..599 -> "Steam 服务器繁忙"
                res.code == 401 || res.code == 403 -> "登录已过期"
                else -> "请求失败（HTTP ${res.code}）"
            }
            return null
        }
        val t = res.body.trim()
        if (!t.startsWith("{")) {
            lastPriceError = "响应非 JSON（长度 ${t.length}）"
            return null
        }
        val json = try {
            JSONObject(t)
        } catch (e: Exception) {
            lastPriceError = "JSON 解析失败"
            return null
        }
        if (!json.optBoolean("success")) {
            lastPriceError = "success=false"
            return null
        }
        return PriceInfo(
            lowest = parsePrice(json.optString("lowest_price")),
            median = parsePrice(json.optString("median_price")),
            volume = json.optString("volume").replace(",", "").toIntOrNull() ?: 0
        )
    }

    /** 拉取价格走势历史（与 Steam 官方市场挂单页走势图同源） */
    /**
     * 查询价格走势历史。
     *
     * 失败原因通过 lastHistoryError 带出：这个接口的限流比 priceoverview 严格得多，
     * 出口 IP 一旦被限就长期返回 429。此前四种失败一律返回空列表，
     * 界面只能显示「暂无走势数据」，分不清是限流还是真的没人成交。
     *
     * 注意：这里不记录任何 IP 地址——判断是否被限流只需 HTTP 状态码，
     * 而日志要能被用户放心导出，不该牵连网络出口信息。
     */
    var lastHistoryError: String = ""

    /**
     * 登录态失效时的回调（HTTP 401 / 403）。
     *
     * 这类失败与「网络抖动」「接口没数据」性质完全不同：
     * 库存接口因为 steamId 在 URL 里，未登录也能拉到，
     * 所以用户会看到「卡片正常、地区和钱包空白、上架失败」三个互不相关的现象。
     * 只有把根因明确告诉用户，才不会让人以为是功能坏了。
     */
    var onAuthExpired: (() -> Unit)? = null

    /**
     * 汇总 Cookie 中出现了哪些键名，以及关键登录项是否存在。
     *
     * 只输出键名清单与布尔标记，不含任何键值，因此可以安全写进诊断日志。
     * pricehistory 现在对匿名请求一律返回 400，需要凭此判断是缺 sessionid
     * 还是 Steam 端要求了别的登录凭据。
     */
    private fun describeCookieKeys(): String {
        if (cookies.isBlank()) return "无 Cookie"
        val keys = cookies.split(';')
            .mapNotNull { part ->
                val k = part.substringBefore('=', "").trim()
                k.ifBlank { null }
            }
            .sorted()
        val hasSecure = "steamLoginSecure" in keys
        val hasSession = "sessionid" in keys
        val hasCountry = "steamCountry" in keys
        val names = keys.joinToString(",")
        return "共 " + keys.size + " 项 [" + names + "] " +
            "steamLoginSecure=" + hasSecure +
            " sessionid=" + hasSession +
            " steamCountry=" + hasCountry
    }

    fun fetchPriceHistory(hashName: String): List<PricePoint> {
        lastHistoryError = ""
        val url = "https://steamcommunity.com/market/pricehistory/" +
                "?country=${Currency.current.countryCode}&currency=${Currency.current.currencyId}" +
                "&appid=753&market_hash_name=" +
                URLEncoder.encode(hashName, "UTF-8")
        val res = try {
            getRaw(url, referer = "https://steamcommunity.com/market/", withCookie = true)
        } catch (e: Exception) {
            lastHistoryError = "网络异常 ${e.javaClass.simpleName}"
            return emptyList()
        }
        if (res.code == 429) {
            lastHistoryError = "HTTP 429"
            return emptyList()
        }
        if (res.code != 200) {
            // 走势接口 400 是 Steam 对走势数据的访问限制，不是「请求太快」，
            // 把原因写清楚，避免界面提示成限流让人去等。
            lastHistoryError = if (res.code == 400) {
                "Steam 限制了走势数据访问（HTTP 400）"
            } else {
                "HTTP ${res.code}"
            }
            // 走势接口在缺少登录态时会返回 400 且响应体为空数组。
            // 这里只记录 Cookie 的键名与是否存在，绝不记录键值——
            // 目的是判断是否缺 sessionid 之类的必需项，同时保证日志可安全外发。
            Diagnostics.log("走势请求 Cookie 概况 · ${describeCookieKeys()}")
            return emptyList()
        }
        val t = res.body.trim()
        // 走势接口对没有成交记录的物品返回空数组 []，这属于「确实没有数据」，
        // 不是网络失败，也不该让用户看出「暂无走势数据」却不知道原因。
        if (t == "[]") {
            lastHistoryError = "该物品暂无成交记录"
            return emptyList()
        }
        if (!t.startsWith("{")) {
            lastHistoryError = "响应非 JSON"
            return emptyList()
        }
        val json = try {
            JSONObject(t)
        } catch (e: Exception) {
            lastHistoryError = "JSON 解析失败"
            return emptyList()
        }
        if (!json.optBoolean("success")) {
            lastHistoryError = "success=false"
            return emptyList()
        }
        val arr = json.optJSONArray("prices") ?: return emptyList()
        val out = ArrayList<PricePoint>(arr.length())
        for (i in 0 until arr.length()) {
            val p = arr.optJSONArray(i) ?: continue
            out.add(
                PricePoint(
                    date = p.optString(0).substringBeforeLast(":"),
                    price = p.optDouble(1),
                    volume = p.optString(2).replace(",", "").toIntOrNull() ?: 0
                )
            )
        }
        return out
    }

    /**
     * 解析 Steam 返回的价格字符串为「分」。
     *
     * 直接用浮点乘 100 再转 Long 会因二进制浮点误差截断，
     * 例如 ¥0.29 会算成 28 分、¥1.13 会算成 112 分。
     * 这里改用 BigDecimal 并以 HALF_UP 取整，保证 ¥0.29 → 29 分。
     */
    private fun parsePrice(s: String): Long? {
        val raw = Regex("""(\d+(?:\.\d+)?)""").find(s)?.groupValues?.getOrNull(1) ?: return null
        return try {
            java.math.BigDecimal(raw)
                .movePointRight(2)
                .setScale(0, java.math.RoundingMode.HALF_UP)
                .toLong()
        } catch (_: NumberFormatException) {
            null
        }
    }

    /**
     * 上架单张物品，priceCents 为卖家实收价（分）。
     *
     * 注意 Steam 的 price 参数是**卖家实收**，不含手续费；
     * 买家实际支付 = 实收 + 5% 平台费 + 10% 发行商费（各最低 1 分）。
     */
    /**
     * 上架单张卡。
     *
     * @param maxAttempts 限流时的最多尝试次数。
     *   首张卡用 3 次以判断账号是否被限流；一旦确认限流，
     *   后续卡传 1，即只发一次不重试——此时重试只会让每张卡都白等
     *   一到两分钟，而结果几乎注定还是 429。
     */
    fun sellItem(
        sessionId: String,
        assetId: String,
        priceCents: Long,
        maxAttempts: Int = 2
    ): JSONObject {
        val body = FormBody.Builder()
            .add("sessionid", sessionId)
            .add("appid", "753")
            .add("contextid", "6")
            .add("assetid", assetId)
            .add("amount", "1")
            .add("price", priceCents.toString())
            .build()

        // 上架接口的限流退避。
        // 结论来自实测：账号被 Steam 限流后，几分钟内的重试几乎必失败，
        // 拉长等待只是让用户干等，并不能改变结果。
        // 因此这里只用 3/6 秒的短退避——够用于过滤偶发抖动，
        // 又不至于让一次失败拖住整批；是否真的被限流交给上层按结果判断。
        var res: HttpRes? = null
        var rateAttempts = 0
        var rateWaited = 0L
        // 退避只做最短等待：实测账号一旦被限流，多等几秒也几乎不可能恢复，
        // 长时间 sleep 只是让用户干等。这里统一 2/3 秒，
        // 并忽略服务端 Retry-After 给的较长建议值（那通常是分钟级，
        // 照做会把单张卡拖住十几秒甚至更久）。
        val delays = longArrayOf(2, 3)
        for (attempt in 1..maxAttempts.coerceIn(1, 2)) {
            val r = postRaw(
                "https://steamcommunity.com/market/sellitem/",
                body,
                "https://steamcommunity.com/market/"
            )
            if (r.code == 429) {
                rateAttempts++
                val wait = delays[(attempt - 1).coerceAtMost(delays.size - 1)]
                rateWaited += wait
                Thread.sleep(wait * 1000L)
                continue
            }
            res = r
            break
        }
        if (rateAttempts > 0) {
            Diagnostics.logRateLimit(
                endpoint = "上架卡牌",
                attempts = rateAttempts,
                waitedSec = rateWaited.toInt(),
                recovered = res != null
            )
        }
        val finalRes = res ?: return JSONObject()
            .put("success", false)
            .put("rateLimited", true)
            .put("message", "Steam 限流（HTTP 429），请稍后再试")



        val t = finalRes.body.trim()
        // 401/403 是凭据失效，与「Steam 拒绝上架」不是一回事，必须分开告知。
        if (finalRes.code == 401 || finalRes.code == 403) {
            onAuthExpired?.invoke()
            Diagnostics.log("上架卡牌 · 登录状态已失效（HTTP ${finalRes.code}）")
            return JSONObject()
                .put("success", false)
                .put("authExpired", true)
                .put("message", "登录已过期，请到「我的」页重新登录后再试")
        }
        if (!t.startsWith("{")) {
            return JSONObject()
                .put("success", false)
                .put("message", "HTTP ${finalRes.code}，请稍后重试")
        }
        val json = try {
            JSONObject(t)
        } catch (_: Exception) {
            return JSONObject()
                .put("success", false)
                .put("message", "Steam 返回了无法解析的响应")
        }
        // Steam 拒绝上架时，`message` 往往只是「请刷新页面并重试」这类笼统话，
        // 真正的原因在同一个响应体的其它字段里（例如 errmsg / strError / 需求确认标记）。
        // 这里把完整响应体记进诊断日志，日志已统一脱敏，不含凭据；
        // 不这样做就只能对着笼统一句话猜原因。
        if (!json.optBoolean("success")) {
            Diagnostics.log("上架返回 · HTTP ${finalRes.code} · $t")
        }
        return json
    }
}
