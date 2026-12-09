package com.aarush.vole.data.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class VaultStore(ctx: Context) {
    private val prefs: SharedPreferences

    init {
        val masterKey = MasterKey.Builder(ctx)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        prefs = EncryptedSharedPreferences.create(
            ctx,
            "vole_vault_v1",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    var geminiApiKey: String
        get() = prefs.getString(KEY_GEMINI, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_GEMINI, value.trim()).apply()

    var openRouterApiKey: String
        get() = prefs.getString(KEY_OPENROUTER, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OPENROUTER, value.trim()).apply()

    var termuxSecret: String
        get() = prefs.getString(KEY_TERMUX_SECRET, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TERMUX_SECRET, value.trim()).apply()

    var termuxPort: Int
        get() = prefs.getInt(KEY_TERMUX_PORT, 8765)
        set(value) = prefs.edit().putInt(KEY_TERMUX_PORT, value.coerceIn(1024, 65535)).apply()

    var themeMode: String
        get() = prefs.getString(KEY_THEME_MODE, "SYSTEM").orEmpty()
        set(value) = prefs.edit().putString(KEY_THEME_MODE, value).apply()

    fun hasAnyApiKey(): Boolean = geminiApiKey.isNotBlank() || openRouterApiKey.isNotBlank()

    companion object {
        private const val KEY_GEMINI = "gemini_api_key"
        private const val KEY_OPENROUTER = "openrouter_api_key"
        private const val KEY_TERMUX_SECRET = "termux_hmac_secret"
        private const val KEY_TERMUX_PORT = "termux_port"
        private const val KEY_THEME_MODE = "theme_mode"
    }
}
