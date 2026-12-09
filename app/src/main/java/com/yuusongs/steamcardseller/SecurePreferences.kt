package com.yuusongs.steamcardseller

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * SharedPreferences wrapper that keeps Steam credentials out of plaintext.
 *
 * Non-sensitive UI preferences remain in the original "cfg" store. Sensitive values are
 * encrypted with an AES-256-GCM key held by Android Keystore and stored in "secure_cfg".
 * Existing plaintext values are migrated lazily and removed from the old store.
 */
class SecurePreferences(context: Context) {

    private val appContext = context.applicationContext
    private val legacy = appContext.getSharedPreferences(LEGACY_STORE, Context.MODE_PRIVATE)
    private val secure = appContext.getSharedPreferences(SECURE_STORE, Context.MODE_PRIVATE)

    init {
        // Migrate every credential, including values such as refreshToken that are not read
        // during a normal app startup.
        synchronized(LOCK) {
            SENSITIVE_KEYS.forEach { key ->
                if (!legacy.contains(key)) return@forEach
                // Never delete the ciphertext when it cannot be read: a transient Keystore
                // failure must not destroy the only remaining copy of the credential.
                if (decryptStored(key, dropOnFailure = false) != null) {
                    // Encrypted copy is healthy; remove the stale plaintext.
                    legacy.edit().remove(key).commit()
                } else {
                    migrateLegacy(key)
                }
            }
        }
    }

    fun getString(key: String, defaultValue: String?): String? {
        if (key !in SENSITIVE_KEYS) return legacy.getString(key, defaultValue)
        return synchronized(LOCK) {
            // Read without dropping the ciphertext; fall back to the legacy plaintext.
            decryptStored(key, dropOnFailure = false)
                ?: migrateLegacy(key)
                ?: defaultValue
        }
    }

    fun getSecureString(key: String, defaultValue: String? = null): String? =
        synchronized(LOCK) { decryptStored(key, dropOnFailure = false) ?: defaultValue }

    fun getBoolean(key: String, defaultValue: Boolean): Boolean =
        legacy.getBoolean(key, defaultValue)

    fun getInt(key: String, defaultValue: Int): Int = legacy.getInt(key, defaultValue)

    /** All keys currently stored in the encrypted store. */
    fun secureKeys(): Set<String> = synchronized(LOCK) { secure.all.keys.toSet() }

    fun edit(): Editor = Editor()

    inner class Editor {
        private val legacyEditor = legacy.edit()
        private val secureEditor = secure.edit()
        private val legacyKeysToRemove = mutableSetOf<String>()
        private val secureKeysToRemove = mutableSetOf<String>()
        private var clearAll = false

        fun putString(key: String, value: String?): Editor {
            if (key in SENSITIVE_KEYS) {
                putSecureString(key, value)
            } else if (value == null) {
                legacyEditor.remove(key)
            } else {
                legacyEditor.putString(key, value)
            }
            return this
        }

        fun putSecureString(key: String, value: String?): Editor {
            legacyKeysToRemove += key
            if (value.isNullOrEmpty()) {
                secureKeysToRemove += key
            } else {
                val bytes = safeEncrypt(value.toByteArray(Charsets.UTF_8))
                if (bytes == null) {
                    secureKeysToRemove += key
                } else {
                    secureEditor.putString(key, encode(bytes))
                }
            }
            return this
        }

        fun putBoolean(key: String, value: Boolean): Editor = apply {
            legacyEditor.putBoolean(key, value)
        }

        fun putInt(key: String, value: Int): Editor = apply {
            legacyEditor.putInt(key, value)
        }

        fun remove(key: String): Editor = apply {
            legacyKeysToRemove += key
            secureKeysToRemove += key
        }

        fun clear(): Editor = apply {
            clearAll = true
        }

        fun apply() {
            synchronized(LOCK) {
                if (clearAll) {
                    secureEditor.clear()
                    legacyEditor.clear()
                } else {
                    secureKeysToRemove.forEach { secureEditor.remove(it) }
                    legacyKeysToRemove.forEach { legacyEditor.remove(it) }
                }
                // Credentials must be on disk before the process can be killed, otherwise a
                // swipe-away loses the login state. commit() is synchronous on purpose.
                secureEditor.commit()
                legacyEditor.commit()
            }
        }
    }

    private fun migrateLegacy(key: String): String? {
        val plaintext = legacy.getString(key, null) ?: return null
        if (plaintext.isEmpty()) {
            legacy.edit().remove(key).apply()
            return null
        }
        val encrypted = safeEncrypt(plaintext.toByteArray(Charsets.UTF_8))?.let { encode(it) } ?: return null
        // Only drop the plaintext after the encrypted copy is committed successfully.
        if (secure.edit().putString(key, encrypted).commit()) {
            legacy.edit().remove(key).commit()
        }
        return plaintext
    }

    private fun decryptStored(key: String, dropOnFailure: Boolean = true): String? {
        val encoded = secure.getString(key, null) ?: return null
        return try {
            val payload = decode(encoded)
            require(payload.size >= 1 + IV_SIZE + GCM_TAG_BITS / 8 && payload[0] == FORMAT_VERSION) {
                "Unsupported secure preference format"
            }
            val iv = payload.copyOfRange(1, 1 + IV_SIZE)
            val ciphertext = payload.copyOfRange(1 + IV_SIZE, payload.size)
            val cipher = cipher()
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: InvalidKeyException) {
            resetKey()
            if (dropOnFailure) secure.edit().remove(key).apply()
            null
        } catch (e: ProviderException) {
            resetKey()
            if (dropOnFailure) secure.edit().remove(key).apply()
            null
        } catch (e: GeneralSecurityException) {
            // Keystore key may be invalidated (backup restore, ROM issue). Only drop the
            // ciphertext when the caller allows it; otherwise keep the data for a retry.
            if (dropOnFailure) secure.edit().remove(key).apply()
            null
        } catch (_: IllegalArgumentException) {
            if (dropOnFailure) secure.edit().remove(key).apply()
            null
        } catch (_: RuntimeException) {
            // ProviderException and other runtime failures must never escape.
            if (dropOnFailure) secure.edit().remove(key).apply()
            null
        }
    }

    private fun encrypt(plaintext: ByteArray): ByteArray {
        return try {
            encryptWithKey(getOrCreateKey(), plaintext)
        } catch (e: InvalidKeyException) {
            resetKey()
            encryptWithKey(getOrCreateKey(forceReset = true), plaintext)
        } catch (e: ProviderException) {
            resetKey()
            encryptWithKey(getOrCreateKey(forceReset = true), plaintext)
        }
    }

    private fun encryptWithKey(key: SecretKey, plaintext: ByteArray): ByteArray {
        val cipher = cipher()
        // Android Keystore implementations commonly require the provider to generate the
        // GCM IV when randomized encryption is enabled. Supplying GCMParameterSpec here
        // throws InvalidAlgorithmParameterException on some devices.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv.size == IV_SIZE) { "Unexpected GCM IV size: ${iv.size}" }
        return byteArrayOf(FORMAT_VERSION) + iv + cipher.doFinal(plaintext)
    }

    /** Keystore failures must not escape into Activity lifecycle callbacks. */
    private fun safeEncrypt(plaintext: ByteArray): ByteArray? = try {
        encrypt(plaintext)
    } catch (e: GeneralSecurityException) {
        null
    } catch (e: RuntimeException) {
        null
    }

    private fun cipher(): Cipher = Cipher.getInstance(TRANSFORMATION)

    private fun getOrCreateKey(forceReset: Boolean = false): SecretKey = synchronized(LOCK) {
        val keyStore = runCatching {
            KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
        }.getOrNull()
        if (keyStore == null) {
            throw IllegalStateException("Android Keystore unavailable")
        }
        if (forceReset) {
            runCatching { keyStore.deleteEntry(KEY_ALIAS) }
        }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let {
            return@synchronized it.secretKey
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEY_STORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        val key = generator.generateKey()
        key
    }

    private fun resetKey() {
        try {
            val keyStore = KeyStore.getInstance(ANDROID_KEY_STORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
        } catch (e: Exception) {
        }
    }

    private fun encode(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun decode(value: String): ByteArray = Base64.decode(value, Base64.NO_WRAP)

    companion object {
        private const val LEGACY_STORE = "cfg"
        private const val SECURE_STORE = "secure_cfg"
        private const val ANDROID_KEY_STORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "steamcardseller.credentials.aes"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_SIZE_BITS = 256
        private const val GCM_TAG_BITS = 128
        private const val IV_SIZE = 12
        private const val FORMAT_VERSION: Byte = 1
        private val LOCK = Any()
        private val secureRandom = java.security.SecureRandom()

        private val SENSITIVE_KEYS = setOf(
            "cookies",
            "steamId",
            "sessionId",
            "refreshToken",
            "accountName",
            "identitySecret",
            "lastAccount"
        )
    }
}
