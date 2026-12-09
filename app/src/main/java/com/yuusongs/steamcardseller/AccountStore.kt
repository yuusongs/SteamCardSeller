package com.yuusongs.steamcardseller

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class StoredAccount(
    val steamId: String,
    val nickname: String,
    val avatarUrl: String,
    val cookies: String,
    val sessionId: String,
    val refreshToken: String,
    val accountName: String,
    val identitySecret: String,
    val autoConfirm: Boolean,
    val normalMode: Int,
    val foilMode: Int
)

/** Encrypted, per-account local storage. Account records never share credentials or settings. */
class AccountStore(context: Context) {

    private val prefsContext = context.applicationContext
    private val prefs = SecurePreferences(prefsContext)

    fun listAccounts(): List<StoredAccount> = safe {
        val accounts = linkedMapOf<String, StoredAccount>()
        readIds().forEach { id ->
            readAccount(id)?.let { accounts[it.steamId] = it }
        }
        accounts.values.sortedBy { it.nickname }
    } ?: emptyList()

    /** All stored account records, discovered independently of the id list. */
    fun allStoredAccounts(): List<StoredAccount> = safe {
        val accounts = linkedMapOf<String, StoredAccount>()
        readIds().forEach { id ->
            readAccount(id)?.let { accounts[it.steamId] = it }
        }
        // Recover records even if the id list was lost by scanning the encrypted store.
        prefs.secureKeys()
            .filter { it.startsWith(ACCOUNT_PREFIX) }
            .map { it.removePrefix(ACCOUNT_PREFIX) }
            .forEach { id ->
                if (!accounts.containsKey(id)) {
                    readAccount(id)?.let { accounts[it.steamId] = it }
                }
            }
        accounts.values.toList()    } ?: emptyList()

    fun getCurrentAccount(): StoredAccount? = safe {
        val id = prefs.getSecureString(KEY_CURRENT) ?: run {
            return@safe null
        }
        val account = readAccount(id)
        account
    }

    /** Storage failures must be contained so the caller can fall back to the login page. */
    private fun <T> safe(block: () -> T): T? = try {
        block()
    } catch (_: Exception) {
        null
    }

    fun saveAccount(account: StoredAccount) = safe {
        val ids = readIds().toMutableList()
        ids.remove(account.steamId)
        ids.add(0, account.steamId)
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        // One editor, one synchronous commit: the account record, the id list and the
        // current-account pointer must land together or the login state is lost.
        prefs.edit()
            .putSecureString("account:${account.steamId}", accountJson(account))
            .putSecureString(KEY_IDS, arr.toString())
            .putSecureString(KEY_CURRENT, account.steamId)
            .apply()
    } ?: Unit

    fun setCurrent(steamId: String) = safe {
        if (readAccount(steamId) != null) {
            prefs.edit().putSecureString(KEY_CURRENT, steamId).apply()
        }
    } ?: Unit

    fun updateProfile(steamId: String, nickname: String, avatarUrl: String) = safe {
        val account = readAccount(steamId) ?: return@safe
        writeAccount(account.copy(nickname = nickname, avatarUrl = avatarUrl))
    } ?: Unit

    /**
     * 清理旧版本写入的脏数据：v1.0.0 / v1.0.1 在抓不到社区昵称时，
     * 会把「账户名」（登录用的标识）当成昵称存进 nickname 字段。
     * 表现就是离线状态下昵称位置显示成登录名而不是社区昵称。
     *
     * 这里把「昵称等于账户名」的记录清空昵称，等下次联网抓取真实昵称后回填。
     * 真实昵称恰好和登录名相同的账号，清空后会重新抓回同一个值，无副作用。
     */
    fun purgeAccountNameAsNickname(): Int = safe {
        var purged = 0
        allStoredAccounts().forEach { account ->
            val loginName = account.accountName.trim()
            val nickname = account.nickname.trim()
            if (loginName.isNotEmpty() && nickname == loginName) {
                writeAccount(account.copy(nickname = ""))
                purged++
            }
        }
        purged
    } ?: 0

    fun removeAccount(steamId: String) = safe {
        prefs.edit().remove("account:$steamId").apply()
        writeIds(readIds().filterNot { it == steamId })
        if (prefs.getSecureString(KEY_CURRENT) == steamId) {
            prefs.edit().remove(KEY_CURRENT).apply()
        }
    } ?: Unit

    fun clearCurrent() = safe {
        prefs.edit().remove(KEY_CURRENT).apply()
    } ?: Unit

    /** Import the old single-account preference layout once, then keep using account records. */
    fun migrateLegacyIfNeeded(): StoredAccount? = safe {
        getCurrentAccount()?.let { return@safe it }
        // Fallback: the current pointer may be missing even though an account record exists
        // (for example after an interrupted write). Adopt a stored account.
        val storedAccounts = allStoredAccounts()
        storedAccounts.firstOrNull()?.let {
            prefs.edit().putSecureString(KEY_CURRENT, it.steamId).apply()
            return@safe it
        }
        val steamId = prefs.getString("steamId", "") ?: ""
        val cookies = prefs.getString("cookies", "") ?: ""
        if (!SteamApi.isValidSteamId64(steamId) || cookies.isBlank()) return@safe null
        val account = StoredAccount(
            steamId = steamId,
            nickname = prefs.getString("accountName", "") ?: "",
            avatarUrl = "",
            cookies = cookies,
            sessionId = prefs.getString("sessionId", "") ?: "",
            refreshToken = prefs.getString("refreshToken", "") ?: "",
            accountName = prefs.getString("accountName", "") ?: "",
            identitySecret = prefs.getString("identitySecret", "") ?: "",
            autoConfirm = prefs.getBoolean("autoConfirm", false),
            normalMode = prefs.getInt("normalMode", 0),
            foilMode = prefs.getInt("foilMode", 0)
        )
        saveAccount(account)
        account
    }

    private fun readIds(): List<String> {
        val raw = prefs.getSecureString(KEY_IDS) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }.distinct()
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeIds(ids: List<String>) {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        prefs.edit().putSecureString(KEY_IDS, arr.toString()).apply()
    }

    private fun readAccount(steamId: String): StoredAccount? {
        val raw = prefs.getSecureString("account:$steamId") ?: return null
        return try {
            val json = JSONObject(raw)
            StoredAccount(
                steamId = json.optString("steamId", steamId),
                nickname = json.optString("nickname"),
                avatarUrl = json.optString("avatarUrl"),
                cookies = json.optString("cookies"),
                sessionId = json.optString("sessionId"),
                refreshToken = json.optString("refreshToken"),
                accountName = json.optString("accountName"),
                identitySecret = json.optString("identitySecret"),
                autoConfirm = json.optBoolean("autoConfirm", false),
                normalMode = json.optInt("normalMode", 0),
                foilMode = json.optInt("foilMode", 0)
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun writeAccount(account: StoredAccount) {
        prefs.edit().putSecureString("account:${account.steamId}", accountJson(account)).apply()
    }

    private fun accountJson(account: StoredAccount): String = JSONObject().apply {
        put("steamId", account.steamId)
        put("nickname", account.nickname)
        put("avatarUrl", account.avatarUrl)
        put("cookies", account.cookies)
        put("sessionId", account.sessionId)
        put("refreshToken", account.refreshToken)
        put("accountName", account.accountName)
        put("identitySecret", account.identitySecret)
        put("autoConfirm", account.autoConfirm)
        put("normalMode", account.normalMode)
        put("foilMode", account.foilMode)
    }.toString()

    companion object {
        private const val KEY_IDS = "account_ids"
        private const val KEY_CURRENT = "current_account"
        private const val ACCOUNT_PREFIX = "account:"
    }
}
