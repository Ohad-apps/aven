package com.ohadapps.aven.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Remove anything that looks like a secret from text before logging/showing. */
fun sanitizeForLog(text: String, vararg secrets: String): String {
    var out = text
    for (s in secrets) {
        if (s.length >= 6) out = out.replace(s, "***")
    }
    out = out.replace(Regex("(?i)bearer\\s+\\S+"), "Bearer ***")
    out = out.replace(Regex("(?i)(api[_-]?key|authorization)\\s*[:=]\\s*\\S+"), "$1 ***")
    out = out.replace(Regex("\\b(nvapi-|sk-)[A-Za-z0-9_\\-]{8,}"), "***")
    return out
}

/** BYOK settings. API key encrypted AES-GCM with a key that never leaves Android Keystore. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("aven_settings", Context.MODE_PRIVATE)

    var baseUrl: String
        get() = prefs.getString("base_url", DEFAULT_BASE_URL) ?: DEFAULT_BASE_URL
        set(v) = prefs.edit().putString("base_url", v.trim().trimEnd('/')).apply()

    var model: String
        get() = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) = prefs.edit().putString("model", v.trim()).apply()

    var useLocalParser: Boolean
        get() = prefs.getBoolean("local_parser", true)
        set(v) = prefs.edit().putBoolean("local_parser", v).apply()

    var darkMode: Boolean
        get() = prefs.getBoolean("dark_mode", false)
        set(v) = prefs.edit().putBoolean("dark_mode", v).apply()

    val hasApiKey: Boolean get() = prefs.contains("api_key_enc")

    fun setApiKey(key: String) {
        if (key.isBlank()) {
            prefs.edit().remove("api_key_enc").remove("api_key_iv").apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val enc = cipher.doFinal(key.trim().toByteArray(Charsets.UTF_8))
        prefs.edit()
            .putString("api_key_enc", Base64.encodeToString(enc, Base64.NO_WRAP))
            .putString("api_key_iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .apply()
    }

    fun apiKey(): String? {
        val enc = prefs.getString("api_key_enc", null) ?: return null
        val iv = prefs.getString("api_key_iv", null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey(),
                GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)))
            String(cipher.doFinal(Base64.decode(enc, Base64.NO_WRAP)), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://integrate.api.nvidia.com/v1"
        const val DEFAULT_MODEL = "nvidia/nemotron-3.5-super-vl-120b-a12b"
        private const val ALIAS = "aven_byok_key"
    }
}
