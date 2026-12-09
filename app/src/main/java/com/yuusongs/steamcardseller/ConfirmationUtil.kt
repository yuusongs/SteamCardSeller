package com.yuusongs.steamcardseller

import android.util.Base64
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object ConfirmationUtil {

    private fun hmacSha1(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        return mac.doFinal(data)
    }

    /** Steam App 同款设备 ID：android: + SHA1(steamId) 分段 */
    fun deviceId(steamId: String): String {
        val hex = MessageDigest.getInstance("SHA-1")
            .digest(steamId.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "android:" + hex.substring(0, 8) + "-" + hex.substring(8, 12) +
                "-" + hex.substring(12, 16) + "-" + hex.substring(16, 20) +
                "-" + hex.substring(20, 32)
    }

    /** 确认密钥 = HMAC-SHA1(identity_secret, 8字节时间戳 + tag)，Base64 输出 */
    private fun confKey(identitySecret: String, time: Long, tag: String): String {
        val secret = Base64.decode(identitySecret, Base64.DEFAULT)
        val timeBuf = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(time).array()
        return Base64.encodeToString(
            hmacSha1(secret, timeBuf + tag.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP
        )
    }

    private fun baseParams(base: String, steamId: String, secret: String, tag: String): okhttp3.HttpUrl.Builder {
        val t = System.currentTimeMillis() / 1000
        return base.toHttpUrl().newBuilder()
            .addQueryParameter("p", deviceId(steamId))
            .addQueryParameter("a", steamId)
            .addQueryParameter("k", confKey(secret, t, tag))
            .addQueryParameter("t", t.toString())
            .addQueryParameter("m", "android")
            .addQueryParameter("tag", tag)
    }

    private fun buildRequest(url: okhttp3.HttpUrl, cookies: String): Request =
        Request.Builder().url(url)
            .header("Cookie", cookies)
            .header("X-Requested-With", "com.valvesoftware.android.steam.community")
            .build()

    /** 拉取所有待确认（id 和 nonce） */
    fun fetchConfirmations(
        client: OkHttpClient, cookies: String, steamId: String, identitySecret: String
    ): List<Pair<String, String>> {
        val url = baseParams(
            "https://steamcommunity.com/mobileconf/getlist",
            steamId, identitySecret, "conf"
        ).build()
        val body = client.newCall(buildRequest(url, cookies)).execute().body?.string()
            ?: return emptyList()
        val json = JSONObject(body)
        if (!json.optBoolean("success")) return emptyList()
        val arr = json.optJSONArray("conf") ?: return emptyList()
        val out = mutableListOf<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(o.optString("id") to o.optString("nonce"))
        }
        return out
    }

    /** 一次性确认全部待确认挂单 */
    fun multiConfirm(
        client: OkHttpClient, cookies: String, steamId: String,
        identitySecret: String, confs: List<Pair<String, String>>
    ): Boolean {
        if (confs.isEmpty()) return true
        val b = baseParams(
            "https://steamcommunity.com/mobileconf/multiconfirm",
            steamId, identitySecret, "allow"
        )
        confs.forEach { (id, key) ->
            b.addQueryParameter("cid[]", id).addQueryParameter("ck[]", key)
        }
        val body = client.newCall(buildRequest(b.build(), cookies)).execute().body?.string()
            ?: return false
        return JSONObject(body).optBoolean("success")
    }
}
