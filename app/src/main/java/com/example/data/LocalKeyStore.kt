package com.example.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val TAG = "LocalKeyStore"
private const val KEY_ALIAS = "sunmix_api_key_master_v1"
private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_TAG_BITS = 128
private const val ENC_PREFIX = "enc_v1:"

/**
 * Stores user-entered third-party provider API keys strictly on-device, encrypted at rest
 * with a hardware-backed Android Keystore AES-256-GCM key whenever supported by the device.
 * Also persists lightweight theme/orb/style/voice preferences synchronously to prevent startup flicker.
 * Never logs or syncs API keys.
 */
class LocalKeyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(
        "sunmix_local_provider_keys",
        Context.MODE_PRIVATE
    )

    private fun getOrCreateSecretKey(): SecretKey? = runCatching {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return@runCatching existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        generator.generateKey()
    }.onFailure { e ->
        Log.w(TAG, "Android Keystore unavailable; cannot encrypt API key at rest", e)
    }.getOrNull()

    private fun encrypt(plainText: String): String {
        val secretKey = getOrCreateSecretKey() ?: return plainText
        return runCatching {
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val cipherBytes = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + cipherBytes.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(cipherBytes, 0, combined, iv.size, cipherBytes.size)
            ENC_PREFIX + Base64.encodeToString(combined, Base64.NO_WRAP)
        }.onFailure { e ->
            Log.w(TAG, "Encryption failed; key will not be logged", e)
        }.getOrDefault(plainText)
    }

    private fun decrypt(stored: String): String {
        if (!stored.startsWith(ENC_PREFIX)) return stored
        val secretKey = getOrCreateSecretKey() ?: return ""
        return runCatching {
            val raw = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (raw.size <= 12) return@runCatching ""
            val iv = raw.copyOfRange(0, 12)
            val cipherBytes = raw.copyOfRange(12, raw.size)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
        }.onFailure { e ->
            Log.w(TAG, "Failed to decrypt stored credential", e)
        }.getOrDefault("")
    }

    fun saveKey(provider: String, apiKey: String) {
        val key = apiKey.trim()
        prefs.edit().apply {
            if (key.isEmpty()) remove(prefKey(provider))
            else putString(prefKey(provider), encrypt(key))
        }.commit()
    }

    fun getKey(provider: String): String {
        val raw = prefs.getString(prefKey(provider), "").orEmpty()
        if (raw.isEmpty()) return ""
        if (!raw.startsWith(ENC_PREFIX)) {
            // Migrate any legacy plaintext entry to Android Keystore encryption transparently
            val encrypted = encrypt(raw)
            if (encrypted.startsWith(ENC_PREFIX)) {
                prefs.edit().putString(prefKey(provider), encrypted).commit()
            }
            return raw
        }
        return decrypt(raw)
    }

    fun hasKey(provider: String): Boolean =
        getKey(provider).isNotBlank()

    fun saveCustomBaseUrl(url: String) {
        prefs.edit().putString("custom_base_url", url.trim()).apply()
    }

    fun getCustomBaseUrl(): String =
        prefs.getString("custom_base_url", "").orEmpty()

    fun saveThemeMode(mode: String) {
        prefs.edit().putString("saved_theme_mode", mode).commit()
    }

    fun getThemeMode(): String =
        prefs.getString("saved_theme_mode", "WHITE") ?: "WHITE"

    fun saveOrbId(orbId: String) {
        prefs.edit().putString("saved_orb_id", orbId).commit()
    }

    fun getOrbId(): String =
        prefs.getString("saved_orb_id", "solar_gold") ?: "solar_gold"

    fun saveConversationStyle(style: String) {
        prefs.edit().putString("saved_conversation_style", style).commit()
    }

    fun getConversationStyle(): String =
        prefs.getString("saved_conversation_style", "Adaptive") ?: "Adaptive"

    fun saveVoiceProfile(voice: String) {
        prefs.edit().putString("saved_voice_profile", voice).commit()
    }

    fun getVoiceProfile(): String =
        prefs.getString("saved_voice_profile", "Diya (Calm)") ?: "Diya (Calm)"

    private fun prefKey(provider: String): String =
        "api_key_${provider.lowercase().replace(Regex("[^a-z0-9]"), "_")}"
}
