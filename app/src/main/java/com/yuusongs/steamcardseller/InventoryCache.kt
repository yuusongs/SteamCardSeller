package com.yuusongs.steamcardseller

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 库存列表的本地缓存。
 *
 * 目的只有一个：冷启动时先把上次的卡片直接渲染出来，再去后台刷新。
 * 原实现每次进入都先 allItems.clear() 再等网络，用户看到的是空白页停留数秒，
 * 体感上就是「比之前卡」。
 *
 * 只缓存展示所需字段，不涉及任何凭据；按账号分文件存放，
 * 切换账号不会串数据。价格等易变字段一并缓存，刷新回来会立刻覆盖。
 */
object InventoryCache {

    private const val FILE_PREFIX = "inventory-"

    private fun file(ctx: Context, steamId: String): File =
        File(ctx.filesDir, "$FILE_PREFIX$steamId.json")

    fun load(ctx: Context, steamId: String): List<CardItem> {
        if (steamId.isBlank()) return emptyList()
        val f = file(ctx, steamId)
        if (!f.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(f.readText(Charsets.UTF_8))
            val out = ArrayList<CardItem>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    CardItem(
                        assetId = o.optString("assetId"),
                        name = o.optString("name"),
                        hashName = o.optString("hashName"),
                        amount = o.optInt("amount", 1),
                        isFoil = o.optBoolean("isFoil"),
                        iconUrl = o.optString("iconUrl"),
                        gameName = o.optString("gameName"),
                        lowestCents = o.optLong("lowestCents", -1),
                        medianCents = o.optLong("medianCents", -1),
                        volume24h = o.optInt("volume24h", -1),
                        selected = o.optBoolean("selected", true),
                        customBuyerCents = if (o.has("customBuyerCents")) o.optLong("customBuyerCents") else null,
                        priceError = o.optString("priceError"),
                        sellState = runCatching {
                            SellState.valueOf(o.optString("sellState", "NONE"))
                        }.getOrDefault(SellState.NONE)
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    fun save(ctx: Context, steamId: String, items: List<CardItem>) {
        if (steamId.isBlank() || items.isEmpty()) return
        runCatching {
            val arr = JSONArray()
            items.forEach { c ->
                arr.put(
                    JSONObject().apply {
                        put("assetId", c.assetId)
                        put("name", c.name)
                        put("hashName", c.hashName)
                        put("amount", c.amount)
                        put("isFoil", c.isFoil)
                        put("iconUrl", c.iconUrl)
                        put("gameName", c.gameName)
                        put("lowestCents", c.lowestCents)
                        put("medianCents", c.medianCents)
                        put("volume24h", c.volume24h)
                        put("selected", c.selected)
                        c.customBuyerCents?.let { put("customBuyerCents", it) }
                        put("priceError", c.priceError)
                        put("sellState", c.sellState.name)
                    }
                )
            }
            file(ctx, steamId).writeText(arr.toString(), Charsets.UTF_8)
        }
    }

    fun clear(ctx: Context, steamId: String) {
        if (steamId.isBlank()) return
        runCatching { file(ctx, steamId).delete() }
    }
}
