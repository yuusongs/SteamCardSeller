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
    val avatarUrl: String
)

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
    var customBuyerCents: Long? = null
)

data class PriceInfo(val lowest: Long?, val median: Long?, val volume: Int)

data class PricePoint(val date: String, val price: Double, val volume: Int)

/** 买家最低支付价（分）：实收 1 分 + Steam 费 1 分 + 游戏费 1 分。 */
const val MIN_BUYER_PRICE_CENTS = 3L

/**
 * Steam 社区市场手续费：5% 平台费 + 10% 发行商费。
 *
 * 关键点：两项费用各自向下取整，且各自最低 1 分，不能简单按 15% 一刀切。
 * 算法与 Steam 官方前端一致（参考 aiosteampy 的 calc_market_listing_fee）。
 */
private fun steamFeeCents(receiveCents: Long): Long =
    (receiveCents * 5 / 100).coerceAtLeast(1L) + (receiveCents * 10 / 100).coerceAtLeast(1L)

/** 卖家实收 receiveCents 分时，买家实际需要支付的总价（分）。 */
fun buyerPaysCents(receiveCents: Long): Long = receiveCents + steamFeeCents(receiveCents)

/**
 * 反解买家实付总价：返回满足「买家实付 ≤ 目标价」的最大卖家实收（分）。
 *
 * Steam 的 /market/sellitem/ 接口里 price 参数是**卖家实收**（不含手续费），
 * 买家实际支付的是实收 + 手续费。这里二分出最大可行实收，
 * 保证挂出去的实际价格不会高于目标价（不会因为取整反而亏钱）。
 */
fun receiveCentsForBuyerPrice(buyerCents: Long): Long {
    if (buyerCents < MIN_BUYER_PRICE_CENTS) return 1L
    var low = 1L
    var high = buyerCents
    var best = 1L
    while (low <= high) {
        val mid = (low + high) / 2
        if (buyerPaysCents(mid) <= buyerCents) {
            best = mid
            low = mid + 1
        } else {
            high = mid - 1
        }
    }
    return best
}

/**
 * 定价模式 → 买家支付价（分）。
 * mode: 0=抢最低(-0.01)  1=跟随最低  2=中位价
 */
fun buyerPriceCents(item: CardItem, mode: Int): Long = when (mode) {
    0 -> if (item.lowestCents > MIN_BUYER_PRICE_CENTS) item.lowestCents - 1 else item.lowestCents
    1 -> item.lowestCents
    else -> if (item.medianCents > 0) item.medianCents else item.lowestCents
}.coerceAtLeast(MIN_BUYER_PRICE_CENTS)

/**
 * 卖家实收价（分），即 sellitem 的 price 参数。
 * 注意：不是买家付的价格，两者相差 Steam 的 15% 手续费。
 */
fun receiveCents(item: CardItem, mode: Int): Long =
    receiveCentsForBuyerPrice(buyerPriceCents(item, mode))

/** 单卡自定义价优先，否则使用自动定价策略 */
fun effectiveBuyerCents(item: CardItem, mode: Int): Long =
    item.customBuyerCents ?: buyerPriceCents(item, mode)

/** 单卡自定义价对应的卖家实收价（分） */
fun effectiveReceiveCents(item: CardItem, mode: Int): Long =
    receiveCentsForBuyerPrice(effectiveBuyerCents(item, mode))

class SteamApi(private val cookies: String) {

    companion object {
        private const val UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"
        private val STEAM_ID_64 = Regex("^7656119[0-9]{10}$")

        fun isValidSteamId64(steamId: String): Boolean = STEAM_ID_64.matches(steamId)
    }

    val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .build()

    private data class HttpRes(val code: Int, val body: String)

    private fun getRaw(url: String, referer: String? = null, withCookie: Boolean = true): HttpRes {
        val b = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/json, text/javascript, */*; q=0.01")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
        if (withCookie && cookies.isNotBlank()) b.header("Cookie", cookies)
        referer?.let { b.header("Referer", it) }
        client.newCall(b.build()).execute().use { resp ->
            return HttpRes(resp.code, resp.body?.string() ?: "")
        }
    }

    private fun postRaw(url: String, body: FormBody, referer: String): HttpRes {
        val req = Request.Builder().url(url)
            .header("Cookie", cookies)
            .header("Referer", referer)
            .header("Origin", "https://steamcommunity.com")
            .header("User-Agent", UA)
            .post(body)
            .build()
        client.newCall(req).execute().use { resp ->
            return HttpRes(resp.code, resp.body?.string() ?: "")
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
        try {
            val res = getRaw("https://steamcommunity.com/profiles/$steamId/?xml=1", withCookie = true)
            if (res.code == 200 && !res.body.contains("<error>")) {
                Regex("<steamID><!\\[CDATA\\[(.*?)]]></steamID>").find(res.body)
                    ?.groupValues?.getOrNull(1)?.let { nickname = it.trim() }
                Regex("<avatarFull><!\\[CDATA\\[(.*?)]]></avatarFull>").find(res.body)
                    ?.groupValues?.getOrNull(1)?.let { avatar = it.trim() }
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
            avatarUrl = avatar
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
            for (attempt in 1..3) {
                val r = getRaw(url, referer = referer, withCookie = true)
                if (r.code == 429) {
                    val waitSec = attempt * 3
                    onProgress("触发 Steam 频率限制，${waitSec} 秒后自动重试（$attempt/3）…")
                    Thread.sleep(waitSec * 1000L)
                    continue
                }
                res = r
                break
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
                    throw IllegalStateException("Steam 返回了空库存数据（HTTP ${finalRes.code}），可能是当前代理 IP 被限流，请切换节点重试")
                }
                break
            }
            if (!trimmed.startsWith("{")) {
                throw IllegalStateException("Steam 返回了非 JSON 响应（HTTP ${finalRes.code}），请检查网络或重新登录")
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

    /** 查当前最低挂单价、中位价与 24h 销量（currency=23 人民币） */
    fun fetchPrice(hashName: String): PriceInfo? {
        val url = "https://steamcommunity.com/market/priceoverview/" +
                "?country=CN&currency=23&appid=753&market_hash_name=" +
                URLEncoder.encode(hashName, "UTF-8")
        val res = getRaw(url, referer = "https://steamcommunity.com/market/", withCookie = false)
        if (res.code != 200) return null
        val t = res.body.trim()
        if (!t.startsWith("{")) return null
        val json = JSONObject(t)
        if (!json.optBoolean("success")) return null
        return PriceInfo(
            lowest = parsePrice(json.optString("lowest_price")),
            median = parsePrice(json.optString("median_price")),
            volume = json.optString("volume").replace(",", "").toIntOrNull() ?: 0
        )
    }

    /** 拉取价格走势历史（与 Steam 官方市场挂单页走势图同源） */
    fun fetchPriceHistory(hashName: String): List<PricePoint> {
        val url = "https://steamcommunity.com/market/pricehistory/" +
                "?appid=753&market_hash_name=" + URLEncoder.encode(hashName, "UTF-8")
        val res = getRaw(url, referer = "https://steamcommunity.com/market/", withCookie = true)
        if (res.code != 200) return emptyList()
        val t = res.body.trim()
        if (!t.startsWith("{")) return emptyList()
        val json = JSONObject(t)
        if (!json.optBoolean("success")) return emptyList()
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
    fun sellItem(sessionId: String, assetId: String, priceCents: Long): JSONObject {
        val body = FormBody.Builder()
            .add("sessionid", sessionId)
            .add("appid", "753")
            .add("contextid", "6")
            .add("assetid", assetId)
            .add("amount", "1")
            .add("price", priceCents.toString())
            .build()

        // Steam 对上架接口也会限流，遇到 429 退避后重试，避免整批挂单中途失败。
        var res: HttpRes? = null
        for (attempt in 1..3) {
            val r = postRaw(
                "https://steamcommunity.com/market/sellitem/",
                body,
                "https://steamcommunity.com/market/"
            )
            if (r.code == 429) {
                Thread.sleep((attempt * 3) * 1000L)
                continue
            }
            res = r
            break
        }
        val finalRes = res ?: return JSONObject()
            .put("success", false)
            .put("message", "Steam 限流（HTTP 429），请稍后重试")

        val t = finalRes.body.trim()
        if (!t.startsWith("{")) {
            return JSONObject()
                .put("success", false)
                .put("message", "HTTP ${finalRes.code}，请稍后重试")
        }
        return try {
            JSONObject(t)
        } catch (_: Exception) {
            JSONObject()
                .put("success", false)
                .put("message", "Steam 返回了无法解析的响应")
        }
    }
}
