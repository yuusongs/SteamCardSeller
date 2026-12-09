package com.yuusongs.steamcardseller

import android.util.Base64
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Steam 移动端确认（mobileconf）协议实现。
 *
 * 端点与参数取值均以 Steam 官方 Android App 的行为为准，
 * 并与 node-steamcommunity / maFileTool 两个独立实现交叉核对：
 *
 * - 拉取待确认列表：GET /mobileconf/getlist
 * - 确认单条：      GET /mobileconf/ajaxop?op=allow&cid=..&ck=..
 * - 确认多条：      POST /mobileconf/multiajaxop，表单含 cid[]/ck[]
 *
 * 注意：/mobileconf/multiconfirm 并不存在（实测 HTTP 404），
 * 批量确认必须走 multiajaxop。
 *
 * tag 与 op 是两套取值：
 * - 拉列表：tag=list（或 conf）
 * - 确认：  tag=accept（或 allow），op=allow
 */
object ConfirmationUtil {

    /** Steam 社区市场挂单确认的类型编号（EConfirmationType.MarketListing）。 */
    private const val CONFIRMATION_TYPE_MARKET_LISTING = 3

    /** 官方 Android App 的 User-Agent，Steam 会据此区分客户端。 */
    private const val MOBILE_UA =
        "Dalvik/2.1.0 (Linux; U; Android 9; Valve Steam App Version/3)"

    /** Steam App 同款设备 ID：android: + SHA1(steamId) 分段 */
    fun deviceId(steamId: String): String {
        val hex = MessageDigest.getInstance("SHA-1")
            .digest(steamId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "android:" + hex.substring(0, 8) + "-" + hex.substring(8, 12) +
                "-" + hex.substring(12, 16) + "-" + hex.substring(16, 20) +
                "-" + hex.substring(20, 32)
    }

    /**
     * 确认密钥 = HMAC-SHA1(identity_secret, 8字节时间戳 + tag)，Base64 输出。
     *
     * 时间戳必须是 Steam 服务器时间，不是本机时间：
     * 本机时钟偏移会直接导致确认被 Steam 拒绝。
     */
    private fun confKey(identitySecret: String, time: Long, tag: String): String {
        val secret = Base64.decode(identitySecret, Base64.DEFAULT)
        val timeBuf = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(time).array()
        return Base64.encodeToString(
            hmacSha1(secret, timeBuf + tag.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP
        )
    }

    private fun hmacSha1(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        return mac.doFinal(data)
    }

    /** 查询 Steam 服务器时间，返回与本机时间的差值（秒）。失败返回 null。 */
    fun fetchServerTimeOffset(client: OkHttpClient): Long? = try {
        val request = Request.Builder()
            .url("https://api.steampowered.com/ITwoFactorService/QueryTime/v1")
            .header("User-Agent", MOBILE_UA)
            .post(FormBody.Builder().build())
            .build()
        client.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            val serverTime = JSONObject(body).optJSONObject("response")
                ?.optString("server_time")?.toLongOrNull()
            val localTime = System.currentTimeMillis() / 1000
            if (serverTime != null) serverTime - localTime else null
        }
    } catch (_: Exception) {
        null
    }

    private fun baseParams(
        base: String,
        steamId: String,
        secret: String,
        tag: String,
        timeOffsetSeconds: Long
    ): okhttp3.HttpUrl.Builder {
        val t = System.currentTimeMillis() / 1000 + timeOffsetSeconds
        return base.toHttpUrl().newBuilder()
            .addQueryParameter("p", deviceId(steamId))
            .addQueryParameter("a", steamId)
            .addQueryParameter("k", confKey(secret, t, tag))
            .addQueryParameter("t", t.toString())
            .addQueryParameter("m", "react")
            .addQueryParameter("tag", tag)
    }

    private fun buildRequest(url: okhttp3.HttpUrl, cookies: String): Request =
        Request.Builder().url(url)
            .header("Cookie", cookies)
            .header("User-Agent", MOBILE_UA)
            .header("X-Requested-With", "com.valvesoftware.android.steam.community")
            .build()

    /** 一条待确认记录。 */
    data class PendingConfirmation(
        val id: String,
        val nonce: String,
        /** 2=交易确认 3=市场挂单确认 */
        val type: Int,
        /** 挂单所属对象 ID，用于把确认和具体挂单对应起来 */
        val creator: String
    )

    /**
     * 拉取所有待确认（id 和 nonce）。
     *
     * @param marketListingsOnly 只保留市场挂单确认（type=3）。
     *   默认 true——交易确认涉及把物品交给别人，不应该被「自动确认挂单」顺手一起批掉。
     */
    fun fetchConfirmations(
        client: OkHttpClient,
        cookies: String,
        steamId: String,
        identitySecret: String,
        timeOffsetSeconds: Long = 0L,
        marketListingsOnly: Boolean = true
    ): List<PendingConfirmation> {
        val url = baseParams(
            "https://steamcommunity.com/mobileconf/getlist",
            steamId, identitySecret, "list", timeOffsetSeconds
        ).build()
        val body = client.newCall(buildRequest(url, cookies)).execute().use { resp ->
            resp.body?.string().orEmpty()
        }
        val json = try {
            JSONObject(body)
        } catch (_: Exception) {
            return emptyList()
        }
        if (!json.optBoolean("success")) {
            if (json.optBoolean("needauth")) {
                throw IllegalStateException("Steam 登录状态已失效，请重新登录后再自动确认")
            }
            return emptyList()
        }
        val arr = json.optJSONArray("conf") ?: return emptyList()
        val out = mutableListOf<PendingConfirmation>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val type = o.optInt("type", 0)
            if (marketListingsOnly && type != CONFIRMATION_TYPE_MARKET_LISTING) continue
            val id = o.optString("id")
            if (id.isBlank()) continue
            out.add(
                PendingConfirmation(
                    id = id,
                    nonce = o.optString("nonce"),
                    type = type,
                    creator = o.optString("creator_id")
                )
            )
        }
        return out
    }

    /**
     * 一次性确认全部待确认挂单。
     *
     * 使用 POST /mobileconf/multiajaxop，表单参数为 cid[]/ck[]，
     * op=allow，tag=accept。
     */
    fun multiConfirm(
        client: OkHttpClient,
        cookies: String,
        steamId: String,
        identitySecret: String,
        confs: List<PendingConfirmation>,
        timeOffsetSeconds: Long = 0L
    ): Boolean {
        if (confs.isEmpty()) return true
        val form = FormBody.Builder()
            .add("op", "allow")
            .add("p", deviceId(steamId))
            .add("a", steamId)
            .add("k", confKey(identitySecret, System.currentTimeMillis() / 1000 + timeOffsetSeconds, "accept"))
            .add("t", (System.currentTimeMillis() / 1000 + timeOffsetSeconds).toString())
            .add("m", "react")
            .add("tag", "accept")
        confs.forEach { conf ->
            form.add("cid[]", conf.id)
            form.add("ck[]", conf.nonce)
        }
        val request = Request.Builder()
            .url("https://steamcommunity.com/mobileconf/multiajaxop")
            .header("Cookie", cookies)
            .header("User-Agent", MOBILE_UA)
            .header("X-Requested-With", "com.valvesoftware.android.steam.community")
            .post(form.build())
            .build()
        val body = client.newCall(request).execute().use { resp ->
            resp.body?.string().orEmpty()
        }
        return try {
            JSONObject(body).optBoolean("success")
        } catch (_: Exception) {
            false
        }
    }
}
