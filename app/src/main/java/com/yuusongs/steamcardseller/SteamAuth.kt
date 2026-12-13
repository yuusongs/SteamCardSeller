package com.yuusongs.steamcardseller

import android.util.Base64
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.RSAPublicKeySpec
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher

/**
 * 原生 Steam IAuthenticationService 认证实现（免丑陋 WebView）。
 * 支持：
 * 1) Steam 手机 App 扫码登录（BeginAuthSessionViaQR + PollAuthSessionStatus）
 * 2) 原生账号密码 + 令牌验证码 / App 一键批准登录（BeginAuthSessionViaCredentials）
 * 3) 自动走 finalizelogin + settoken 换取 steamcommunity.com 有效 Cookie
 */
object SteamAuth {

    private const val API = "https://api.steampowered.com/IAuthenticationService"
    private const val FINALIZE = "https://login.steampowered.com/jwt/finalizelogin"
    /** 用 refresh token 换回一次性 transfer nonce 的接口。 */
    private const val JWT_AJAX_REFRESH = "https://login.steampowered.com/jwt/ajaxrefresh"
    /** 浏览器续期时持有的长效 Cookie（约 180 天），续期链路的入口凭据。 */
    private const val COOKIE_REFRESH = "steamRefresh_steam"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36"

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    data class QrSession(
        val clientId: Long,
        val requestId: ByteArray,
        val challengeUrl: String,
        val intervalSec: Float
    )

    data class CredSession(
        val clientId: Long,
        val requestId: ByteArray,
        val steamId: Long,
        val intervalSec: Float,
        /** 允许的二次验证类型：2=邮箱码 3=手机令牌码 4=Steam App 确认 5=邮箱链接 */
        val guardTypes: List<Int>,
        val extendedError: String
    )

    data class PollResult(
        val newClientId: Long = 0,
        val newChallengeUrl: String = "",
        val refreshToken: String = "",
        val accessToken: String = "",
        val accountName: String = "",
        val hadRemoteInteraction: Boolean = false
    )

    data class LoginTokens(
        val steamId: String,
        val sessionId: String,
        val cookies: String,
        val refreshToken: String,
        val accountName: String
    )

    // ---------- 极简 Protobuf 编解码 ----------

    private class PbWriter {
        private val out = ByteArrayOutputStream()
        private fun varint(v: Long) {
            var x = v
            while ((x and 0x7FL.inv()) != 0L) {
                out.write(((x and 0x7F) or 0x80).toInt())
                x = x ushr 7
            }
            out.write((x and 0x7F).toInt())
        }

        fun u64(field: Int, v: Long) {
            varint(((field shl 3) or 0).toLong())
            varint(v)
        }

        fun i32(field: Int, v: Int) = u64(field, v.toLong())
        fun bool(field: Int, v: Boolean) = u64(field, if (v) 1L else 0L)
        fun fixed64(field: Int, v: Long) {
            varint(((field shl 3) or 1).toLong())
            for (i in 0 until 8) out.write(((v ushr (i * 8)) and 0xFF).toInt())
        }

        fun bytes(field: Int, data: ByteArray) {
            varint(((field shl 3) or 2).toLong())
            varint(data.size.toLong())
            out.write(data)
        }

        fun str(field: Int, s: String) = bytes(field, s.toByteArray(Charsets.UTF_8))
        fun toByteArray(): ByteArray = out.toByteArray()
    }

    private class PbField(val num: Int, val wire: Int, val varint: Long = 0, val bytes: ByteArray = ByteArray(0), val f32: Int = 0)

    private fun parsePb(raw: ByteArray): List<PbField> {
        val list = mutableListOf<PbField>()
        var i = 0
        fun readVarint(): Long {
            var res = 0L
            var shift = 0
            while (i < raw.size) {
                val b = raw[i++].toInt() and 0xFF
                res = res or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) break
                shift += 7
            }
            return res
        }
        while (i < raw.size) {
            val tag = readVarint().toInt()
            val num = tag ushr 3
            val wire = tag and 7
            when (wire) {
                0 -> list.add(PbField(num, wire, varint = readVarint()))
                1 -> {
                    var v = 0L
                    for (k in 0 until 8) if (i < raw.size) v = v or ((raw[i++].toLong() and 0xFF) shl (k * 8))
                    list.add(PbField(num, wire, varint = v))
                }
                2 -> {
                    val len = readVarint().toInt().coerceAtLeast(0)
                    val end = (i + len).coerceAtMost(raw.size)
                    val slice = raw.copyOfRange(i, end)
                    i = end
                    list.add(PbField(num, wire, bytes = slice))
                }
                5 -> {
                    var v = 0
                    for (k in 0 until 4) if (i < raw.size) v = v or ((raw[i++].toInt() and 0xFF) shl (k * 8))
                    list.add(PbField(num, wire, f32 = v))
                }
                else -> break
            }
        }
        return list
    }

    private fun List<PbField>.u64(n: Int) = firstOrNull { it.num == n }?.varint ?: 0L
    private fun List<PbField>.str(n: Int) = firstOrNull { it.num == n }?.bytes?.toString(Charsets.UTF_8) ?: ""
    private fun List<PbField>.bytes(n: Int) = firstOrNull { it.num == n }?.bytes ?: ByteArray(0)
    private fun List<PbField>.f32(n: Int) = firstOrNull { it.num == n }?.let { Float.fromBits(it.f32) } ?: 5f

    private fun postProto(endpoint: String, payload: ByteArray): Pair<Int, ByteArray> {
        val b64 = Base64.encodeToString(payload, Base64.NO_WRAP)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("input_protobuf_encoded", b64)
            .build()
        val req = Request.Builder()
            .url("$API/$endpoint/v1")
            .header("User-Agent", UA)
            .header("Origin", "https://steamcommunity.com")
            .header("Referer", "https://steamcommunity.com/")
            .post(body)
            .build()
        client.newCall(req).execute().use { resp ->
            val eresult = resp.header("x-eresult")?.toIntOrNull() ?: if (resp.isSuccessful) 1 else -1
            val bytes = resp.body?.bytes() ?: ByteArray(0)
            return eresult to bytes
        }
    }

    // ---------- 1. 扫码登录 ----------

    fun beginQrSession(): QrSession {
        val dd = PbWriter().apply {
            str(1, "SteamCardSeller Android")
            i32(2, 2) // WebBrowser
        }.toByteArray()
        val req = PbWriter().apply {
            str(1, "SteamCardSeller Android")
            i32(2, 2)
            bytes(3, dd)
            str(4, "Community")
        }.toByteArray()

        val (er, raw) = postProto("BeginAuthSessionViaQR", req)
        if (er != 1) throw IllegalStateException("获取二维码失败（Steam 错误码 $er）")
        val f = parsePb(raw)
        val url = f.str(2)
        if (url.isBlank()) throw IllegalStateException("Steam 未返回有效扫码链接")
        return QrSession(
            clientId = f.u64(1),
            requestId = f.bytes(3),
            challengeUrl = url,
            intervalSec = f.f32(4).coerceIn(2f, 10f)
        )
    }

    // ---------- 2. 账密登录 ----------

    fun beginCredentialsSession(accountName: String, password: String): CredSession {
        // 第一步：获取 RSA 公钥
        val rsaReq = PbWriter().apply { str(1, accountName) }.toByteArray()
        val b64 = URLEncoder.encode(Base64.encodeToString(rsaReq, Base64.NO_WRAP), "UTF-8")
        val rsaHttp = Request.Builder()
            .url("$API/GetPasswordRSAPublicKey/v1?origin=https://steamcommunity.com&input_protobuf_encoded=$b64")
            .header("User-Agent", UA)
            .build()
        val (rsaMod, rsaExp, rsaTs) = client.newCall(rsaHttp).execute().use { resp ->
            val er = resp.header("x-eresult")?.toIntOrNull() ?: -1
            if (er != 1) throw IllegalStateException("获取加密公钥失败（错误码 $er）")
            val f = parsePb(resp.body?.bytes() ?: ByteArray(0))
            Triple(f.str(1), f.str(2), f.u64(3))
        }
        if (rsaMod.isBlank() || rsaExp.isBlank()) {
            throw IllegalStateException("无法获取 Steam 加密公钥，请检查网络")
        }

        // 第二步：RSA PKCS#1 v1.5 加密密码
        val pubKey = KeyFactory.getInstance("RSA").generatePublic(
            RSAPublicKeySpec(BigInteger(rsaMod, 16), BigInteger(rsaExp, 16))
        )
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, pubKey)
        val encPwd = Base64.encodeToString(cipher.doFinal(password.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)

        // 第三步：发起认证会话
        val dd = PbWriter().apply {
            str(1, "SteamCardSeller Android")
            i32(2, 2)
        }.toByteArray()
        val authReq = PbWriter().apply {
            str(1, "SteamCardSeller Android")
            str(2, accountName)
            str(3, encPwd)
            u64(4, rsaTs)
            bool(5, true)
            i32(6, 2) // WebBrowser
            i32(7, 1) // Persistent
            str(8, "Community")
            bytes(9, dd)
        }.toByteArray()

        val (er, raw) = postProto("BeginAuthSessionViaCredentials", authReq)
        val f = parsePb(raw)
        val extMsg = f.str(8)
        if (er != 1) {
            throw IllegalStateException(describeAuthError(er, extMsg))
        }
        val guardTypes = f.filter { it.num == 4 }.map { sub -> parsePb(sub.bytes).u64(1).toInt() }
        return CredSession(
            clientId = f.u64(1),
            requestId = f.bytes(2),
            steamId = f.u64(5),
            intervalSec = f.f32(3).coerceIn(2f, 10f),
            guardTypes = guardTypes,
            extendedError = extMsg
        )
    }

    /**
     * 把 Steam 的 EResult 错误码翻译成用户能理解的原因。
     *
     * 这些码是 Steam 内部枚举，不翻译就只能显示「登录被拒绝（错误码 87）」——
     * 用户既不知道发生了什么，也不知道该等还是该改密码。
     * 87 与 84 都是节流，但触发条件不同：84 是通用请求限流，
     * 87 是账号级登录节流，多由短时间内反复尝试触发。
     */
    private fun describeAuthError(er: Int, extMsg: String): String = when (er) {
        // 29 = Fail，Steam 的通用失败码；账号密码认证阶段出现时，
        // 绝大多数情况就是账号或密码不对，其它可能（风控、账号状态）概率较低。
        29 -> "登录失败：请核对账号与密码是否正确"
        5 -> "账号或密码错误"
        63 -> "账号不存在，请核对登录名"
        65 -> "验证码错误或已过期，请重新获取"
        84 -> "尝试次数过多，Steam 暂时限流，请等待几分钟后重试"
        87 -> "登录尝试过于频繁，Steam 暂时拒绝登录。请等待 10~30 分钟后重试，" +
            "或改用扫码登录"
        88 -> "手机令牌验证码不正确，请核对当前显示的 5 位数字"
        89 -> "手机令牌验证码已过期，请重新输入最新验证码"
        93 -> "该账号未绑定手机令牌，无法使用此登录方式"
        else -> extMsg.ifBlank { "登录被拒绝（错误码 $er）" }
    }

    /** 提交 5 位手机令牌码（codeType=3）或邮箱验证码（codeType=2） */
    fun submitGuardCode(clientId: Long, steamId: Long, code: String, codeType: Int) {
        val req = PbWriter().apply {
            u64(1, clientId)
            fixed64(2, steamId)
            str(3, code.trim().uppercase())
            i32(4, codeType)
        }.toByteArray()
        val (er, _) = postProto("UpdateAuthSessionWithSteamGuardCode", req)
        if (er != 1) {
            throw IllegalStateException(describeAuthError(er, ""))
        }
    }

    // ---------- 3. 轮询状态 + 换取社区 Cookie ----------

    fun pollStatus(clientId: Long, requestId: ByteArray): PollResult {
        val req = PbWriter().apply {
            u64(1, clientId)
            bytes(2, requestId)
        }.toByteArray()
        val (er, raw) = postProto("PollAuthSessionStatus", req)
        // 27 = Expired：会话真的废了，只能重来。
        if (er == 27) throw IllegalStateException("登录会话已过期，请刷新二维码重试")
        // 其余非 1 的返回不等于会话失效。Steam 的语义是
        // 「满足任意一个 guard 即完成登录」，用户在手机上拒绝一次批准，
        // 只是这一路没满足，会话仍在等待其它 guard（如手机令牌码）。
        // 因此这里只记录、不抛出，让轮询继续，用户改为输入令牌码仍可完成登录。
        if (er != 1) {
            Diagnostics.log("登录 · 轮询返回错误码 $er（会话继续等待）")
            return PollResult()
        }
        val f = parsePb(raw)
        return PollResult(
            newClientId = f.u64(1),
            newChallengeUrl = f.str(2),
            refreshToken = f.str(3),
            accessToken = f.str(4),
            hadRemoteInteraction = f.u64(5) != 0L,
            accountName = f.str(6)
        )
    }

    /**
     * 静默续期：用已有的 refresh 凭据换回新的 steamLoginSecure，无需用户重新登录。
     *
     * 背景：`steamLoginSecure` 有效期很短（社区共识约一天），浏览器与官方客户端
     * 每次访问 Steam 时都在后台悄悄续期，所以用户感觉「一直在线」。
     * 本应用此前完全没有这一步，Cookie 一到期就直接失效，
     * 表现为：库存能拉（steamId 在 URL 里，不需要登录），
     * 但账单、上架全部 401。
     *
     * 链路（两个坑必须避开，均来自实测记录）：
     * 1) Cookie 值**不能 URL 解码**。`steamRefresh_steam` 形如
     *    `<steamid>%7C%7C<jwt>`，解成 `||` 之后服务端不认。
     * 2) `finalizelogin` 的 `nonce` 必须传 **refresh JWT 本身**，
     *    不是 ajaxrefresh 返回的一次性 transfer nonce。
     *    传错会稳定返回 `{"success":false,"step":"jwt lookup","error":8}`，
     *    而 error 8 的提示会误导成「token 无效 / 已被消费」。
     *
     * @return 续期成功后的完整 Cookie 串；失败返回 null。
     */
    fun refreshSession(cookies: String, fallbackRefreshToken: String = ""): String? {
        val refreshRaw = cookieValue(cookies, COOKIE_REFRESH)
        // 优先用 steamRefresh_steam 里的 JWT；没有则退回登录时保存的 refreshToken。
        // refreshToken 由 finalizelogin 响应体给出，与 Cookie 里的 JWT 同源，
        // 在拿不到 Cookie 时可以作为替代入口。
        val jwt = refreshRaw?.let { raw ->
            // 值有两种形态：`<steamid>||<jwt>` 与 URL 编码过的 `<steamid>%7C%7C<jwt>`。
            // 浏览器实际存储的多为后者，只找 "||" 会直接失败。
            // 这里两种都认，但**取出的 JWT 本身不做 URL 解码**
            // （整串解码会破坏 JWT 里的字符，服务端会拒绝）。
            val sep = raw.indexOf("||")
            if (sep >= 0) {
                raw.substring(sep + 2).takeIf { it.isNotBlank() }
            } else {
                val idx = raw.indexOf("%7C%7C", ignoreCase = true)
                if (idx >= 0) raw.substring(idx + 6).takeIf { it.isNotBlank() } else null
            }
        } ?: fallbackRefreshToken.takeIf { it.isNotBlank() }
            ?: return null
        if (jwt.isBlank()) return null

        return try {
            val sessionId = cookieValue(cookies, "sessionid")
                ?: ByteArray(12).also { SecureRandom().nextBytes(it) }
                    .joinToString("") { "%02x".format(it) }

            val finBody = MultipartBody.Builder().setType(MultipartBody.FORM)
                // 坑 2：nonce 用 refresh JWT 本身
                .addFormDataPart("nonce", jwt)
                .addFormDataPart("sessionid", sessionId)
                .addFormDataPart("redir", "https://steamcommunity.com/login/home/?goto=")
                .build()
            val finReq = Request.Builder()
                .url(FINALIZE)
                .header("User-Agent", UA)
                .header("Origin", "https://steamcommunity.com")
                .header("Referer", "https://steamcommunity.com/")
                .header("Cookie", "$COOKIE_REFRESH=$refreshRaw")
                .post(finBody)
                .build()

            val finJson = client.newCall(finReq).execute().use { resp ->
                val txt = resp.body?.string() ?: ""
                if (!resp.isSuccessful || txt.isBlank()) {
                    Diagnostics.log("会话续期 · finalizelogin 失败（HTTP ${resp.code}）")
                    return null
                }
                JSONObject(txt)
            }
            if (!finJson.optBoolean("success", true)) {
                Diagnostics.log(
                    "会话续期 · finalizelogin 返回失败 · step=${finJson.optString("step")} " +
                        "error=${finJson.optInt("error")}"
                )
                return null
            }
            val steamId = finJson.optString("steamID")
            val transfers = finJson.optJSONArray("transfer_info") ?: return null
            if (steamId.isBlank()) return null

            val collected = LinkedHashMap<String, String>()
            for (i in 0 until transfers.length()) {
                val info = transfers.getJSONObject(i)
                val url = info.optString("url")
                if (!url.contains("/login/settoken")) continue
                val params = info.optJSONObject("params") ?: continue
                val setBody = MultipartBody.Builder().setType(MultipartBody.FORM)
                    .addFormDataPart("nonce", params.optString("nonce"))
                    .addFormDataPart("auth", params.optString("auth"))
                    .addFormDataPart("steamID", steamId)
                    .build()
                val setReq = Request.Builder()
                    .url(url)
                    .header("User-Agent", UA)
                    .header("Cookie", "sessionid=$sessionId")
                    .header("Origin", "https://steamcommunity.com")
                    .header("Referer", "https://steamcommunity.com/")
                    .post(setBody)
                    .build()
                client.newCall(setReq).execute().use { resp ->
                    for (sc in resp.headers("Set-Cookie")) {
                        val kv = sc.substringBefore(";")
                        val name = kv.substringBefore("=", "")
                        val value = kv.substringAfter("=", "")
                        if (name.isBlank() || value.isBlank()) continue
                        collected[name] = value
                    }
                }
            }
            val loginSecure = collected["steamLoginSecure"] ?: return null
            if (loginSecure.isBlank()) return null

            // 新的 Cookie 串：保留原有的非会话项（如 steamCountry、Steam_Language），
            // 再用新值覆盖 sessionid / steamLoginSecure / steamRefresh_steam。
            val merged = LinkedHashMap<String, String>()
            cookies.split("; ").forEach { part ->
                val idx = part.indexOf('=')
                if (idx > 0) merged[part.substring(0, idx)] = part.substring(idx + 1)
            }
            merged.putAll(collected)
            merged["sessionid"] = sessionId
            merged["steamLoginSecure"] = loginSecure
            if (merged["Steam_Language"].isNullOrBlank()) merged["Steam_Language"] = "schinese"
            merged.entries.joinToString("; ") { "${it.key}=${it.value}" }
        } catch (e: Exception) {
            Diagnostics.logFailure("会话续期", e)
            null
        }
    }

    /** 从 Cookie 串里取某个键的原始值（不做 URL 解码）。 */
    private fun cookieValue(cookies: String, name: String): String? =
        cookies.split("; ")
            .firstOrNull { it.startsWith("$name=") }
            ?.substringAfter("=")
            ?.takeIf { it.isNotBlank() }

    /** 用 refresh_token 走 finalizelogin + settoken 拿到 steamcommunity.com Cookie */
    fun finalizeToCookies(refreshToken: String, accountName: String): LoginTokens {
        val sessionBytes = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val sessionId = sessionBytes.joinToString("") { "%02x".format(it) }

        val finBody = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("nonce", refreshToken)
            .addFormDataPart("sessionid", sessionId)
            .addFormDataPart("redir", "https://steamcommunity.com/login/home/?goto=")
            .build()
        val finReq = Request.Builder()
            .url(FINALIZE)
            .header("User-Agent", UA)
            .header("Origin", "https://steamcommunity.com")
            .header("Referer", "https://steamcommunity.com/")
            .post(finBody)
            .build()

        // finalizelogin 自身会下发 login.steampowered.com 域的 Cookie，
        // 其中最重要的是 steamRefresh_steam（长期续期凭据，约 180 天）。
        // 此前这里只读响应体、丢掉全部 Set-Cookie，导致永远拿不到续期能力。
        val loginDomainCookies = LinkedHashMap<String, String>()
        val finJson = client.newCall(finReq).execute().use { resp ->
            for (sc in resp.headers("Set-Cookie")) {
                val kv = sc.substringBefore(";")
                val name = kv.substringBefore("=", "")
                val value = kv.substringAfter("=", "")
                if (name.isNotBlank() && value.isNotBlank()) loginDomainCookies[name] = value
            }
            val txt = resp.body?.string() ?: ""
            if (!resp.isSuccessful || txt.isBlank()) {
                throw IllegalStateException("换取会话失败（HTTP ${resp.code}）")
            }
            JSONObject(txt)
        }

        val steamId = finJson.optString("steamID")
        val transfers = finJson.optJSONArray("transfer_info")
            ?: throw IllegalStateException("登录完成响应缺少 transfer_info")

        var loginSecure = ""
        // settleken 会一并下发 steamCountry 等会话 Cookie。
        // 这些不能丢：sellitem 需要据 steamCountry 判断钱包地区的定价规则，
        // 缺了它挂单会被拒，且只返回一句笼统的「请刷新页面并重试」。
        val extraCookies = LinkedHashMap<String, String>()
        for (i in 0 until transfers.length()) {
            val info = transfers.getJSONObject(i)
            val url = info.optString("url")
            if (!url.contains("steamcommunity.com/login/settoken")) continue
            val params = info.optJSONObject("params") ?: continue
            val setBody = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("nonce", params.optString("nonce"))
                .addFormDataPart("auth", params.optString("auth"))
                .addFormDataPart("steamID", steamId)
                .build()
            val setReq = Request.Builder()
                .url(url)
                .header("User-Agent", UA)
                .header("Cookie", "sessionid=$sessionId")
                .header("Origin", "https://steamcommunity.com")
                .header("Referer", "https://steamcommunity.com/")
                .post(setBody)
                .build()
            client.newCall(setReq).execute().use { resp ->
                for (sc in resp.headers("Set-Cookie")) {
                    val kv = sc.substringBefore(";")
                    val name = kv.substringBefore("=", "")
                    val value = kv.substringAfter("=", "")
                    if (name.isBlank() || value.isBlank()) continue
                    when (name) {
                        "steamLoginSecure" -> if (loginSecure.isBlank()) loginSecure = value
                        "sessionid" -> {}
                        else -> extraCookies[name] = value
                    }
                }
            }
        }
        if (loginSecure.isBlank() || steamId.isBlank()) {
            throw IllegalStateException("未能获取到 Steam 社区登录凭据，请重试")
        }

        // 把 login 域下发的 Cookie（含 steamRefresh_steam）并入，便于后续续期使用。
        loginDomainCookies.forEach { (k, v) ->
            if (k != "sessionid" && !extraCookies.containsKey(k)) extraCookies[k] = v
        }

        val cookieParts = StringBuilder("sessionid=$sessionId; steamLoginSecure=$loginSecure; Steam_Language=schinese")
        extraCookies.forEach { (k, v) -> cookieParts.append("; ").append(k).append("=").append(v) }
        val cookieStr = cookieParts.toString()
        // 续期能力取决于是否拿到 steamRefresh_steam（约 180 天有效期）。
        // 没有它，Cookie 到期后只能重新登录，这里如实记录。
        Diagnostics.log(
            if (extraCookies.containsKey(COOKIE_REFRESH)) {
                "登录凭据 · 已获得长期续期凭据，到期后可自动续期"
            } else {
                "登录凭据 · 未获得长期续期凭据，Cookie 到期后需重新登录"
            }
        )
        return LoginTokens(
            steamId = steamId,
            sessionId = sessionId,
            cookies = cookieStr,
            refreshToken = refreshToken,
            accountName = accountName
        )
    }
}
