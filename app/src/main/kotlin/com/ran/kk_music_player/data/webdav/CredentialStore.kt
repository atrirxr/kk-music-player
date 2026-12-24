package com.ran.kk_music_player.data.webdav

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CredentialStore(context: Context) {

    data class SavedCredentials(
        val url: String,
        val username: String,
        val password: String,
        val trustSelfSigned: Boolean
    )

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun save(credentials: SavedCredentials) {
        val encryptedPassword = encryptPassword(credentials.password)
        val editor = prefs.edit()
            .putString(KEY_URL, credentials.url)
            .putString(KEY_USER, credentials.username)
            .putBoolean(KEY_TRUST_SELF_SIGNED, credentials.trustSelfSigned)
            .remove(KEY_LEGACY_PASS)
        if (encryptedPassword != null) {
            editor.putString(KEY_PASSWORD_ENC, encryptedPassword)
        } else {
            // Never fall back to plaintext password storage
            editor.remove(KEY_PASSWORD_ENC)
        }
        editor.apply()
    }

    fun load(): SavedCredentials {
        val url = prefs.getString(KEY_URL, "").orEmpty()
        val user = prefs.getString(KEY_USER, "").orEmpty()
        val trust = prefs.getBoolean(KEY_TRUST_SELF_SIGNED, false)
        val enc = prefs.getString(KEY_PASSWORD_ENC, null)
        val legacy = prefs.getString(KEY_LEGACY_PASS, null)

        var password = ""
        if (!enc.isNullOrEmpty()) {
            password = decryptPassword(enc).orEmpty()
        } else if (!legacy.isNullOrEmpty()) {
            // Migrate legacy plaintext password to Keystore-backed encryption
            password = legacy
            save(SavedCredentials(url, user, legacy, trust))
        }
        return SavedCredentials(url, user, password, trust)
    }

    fun clear() {
        prefs.edit()
            .remove(KEY_URL)
            .remove(KEY_USER)
            .remove(KEY_PASSWORD_ENC)
            .remove(KEY_LEGACY_PASS)
            .remove(KEY_TRUST_SELF_SIGNED)
            .apply()
    }

    private fun getOrCreateKey(): SecretKey? {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            if (existing != null) {
                existing
            } else {
                val keyGenerator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE
                )
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGenerator.init(spec)
                keyGenerator.generateKey()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun encryptPassword(plain: String): String? {
        return try {
            val key = getOrCreateKey() ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
            Base64.encodeToString(iv + encrypted, Base64.NO_WRAP)
        } catch (_: Exception) {
            null
        }
    }

    private fun decryptPassword(encoded: String): String? {
        return try {
            val key = getOrCreateKey() ?: return null
            val data = Base64.decode(encoded, Base64.NO_WRAP)
            if (data.size <= IV_LENGTH_BYTES) return null
            val iv = data.copyOfRange(0, IV_LENGTH_BYTES)
            val cipherText = data.copyOfRange(IV_LENGTH_BYTES, data.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherText), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private const val PREFS_NAME = "cloud_prefs"
        private const val KEY_URL = "server_url"
        private const val KEY_USER = "username"
        private const val KEY_PASSWORD_ENC = "password_enc"
        private const val KEY_LEGACY_PASS = "password"
        private const val KEY_TRUST_SELF_SIGNED = "trust_self_signed"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "kk_webdav_password_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_LENGTH_BYTES = 12
        private const val GCM_TAG_BITS = 128
    }
}
