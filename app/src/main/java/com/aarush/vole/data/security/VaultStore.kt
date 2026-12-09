package com.aarush.vole.data.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.aarush.vole.BuildConfig
import com.aarush.vole.data.db.ProviderKind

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

    private fun readOrDefault(prefKey: String, buildDefault: String): String =
        prefs.getString(prefKey, "").orEmpty().ifBlank { buildDefault }

    var geminiApiKey: String
        get() = readOrDefault(KEY_GEMINI, BuildConfig.DEFAULT_GEMINI_KEY)
        set(value) = prefs.edit().putString(KEY_GEMINI, value.trim()).apply()

    var openRouterApiKey: String
        get() = readOrDefault(KEY_OPENROUTER, BuildConfig.DEFAULT_OPENROUTER_KEY)
        set(value) = prefs.edit().putString(KEY_OPENROUTER, value.trim()).apply()

    var groqApiKey: String
        get() = readOrDefault(KEY_GROQ, BuildConfig.DEFAULT_GROQ_KEY)
        set(value) = prefs.edit().putString(KEY_GROQ, value.trim()).apply()

    var mistralApiKey: String
        get() = readOrDefault(KEY_MISTRAL, BuildConfig.DEFAULT_MISTRAL_KEY)
        set(value) = prefs.edit().putString(KEY_MISTRAL, value.trim()).apply()

    var chutesApiKey: String
        get() = readOrDefault(KEY_CHUTES, BuildConfig.DEFAULT_CHUTES_KEY)
        set(value) = prefs.edit().putString(KEY_CHUTES, value.trim()).apply()

    var cohereApiKey: String
        get() = readOrDefault(KEY_COHERE, BuildConfig.DEFAULT_COHERE_KEY)
        set(value) = prefs.edit().putString(KEY_COHERE, value.trim()).apply()

    var cloudflareApiToken: String
        get() = readOrDefault(KEY_CLOUDFLARE_TOKEN, BuildConfig.DEFAULT_CLOUDFLARE_TOKEN)
        set(value) = prefs.edit().putString(KEY_CLOUDFLARE_TOKEN, value.trim()).apply()

    var cloudflareAccountId: String
        get() = readOrDefault(KEY_CLOUDFLARE_ACCOUNT, BuildConfig.DEFAULT_CLOUDFLARE_ACCOUNT_ID)
        set(value) = prefs.edit().putString(KEY_CLOUDFLARE_ACCOUNT, value.trim()).apply()

    var termuxSecret: String
        get() = prefs.getString(KEY_TERMUX_SECRET, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_TERMUX_SECRET, value.trim()).apply()

    var termuxPort: Int
        get() = prefs.getInt(KEY_TERMUX_PORT, 8765)
        set(value) = prefs.edit().putInt(KEY_TERMUX_PORT, value.coerceIn(1024, 65535)).apply()

    var themeMode: String
        get() = prefs.getString(KEY_THEME_MODE, "SYSTEM").orEmpty()
        set(value) = prefs.edit().putString(KEY_THEME_MODE, value).apply()

    fun keyFor(provider: ProviderKind): String = when (provider) {
        ProviderKind.GEMINI_FREE -> geminiApiKey
        ProviderKind.OPENROUTER_FREE -> openRouterApiKey
        ProviderKind.GROQ_FREE -> groqApiKey
        ProviderKind.MISTRAL_FREE -> mistralApiKey
        ProviderKind.CHUTES_FREE -> chutesApiKey
        ProviderKind.COHERE_FREE -> cohereApiKey
        ProviderKind.CLOUDFLARE_FREE -> cloudflareApiToken
        ProviderKind.TERMUX_CLI -> termuxSecret
    }

    fun hasKeyFor(provider: ProviderKind): Boolean = when (provider) {
        ProviderKind.CLOUDFLARE_FREE -> cloudflareApiToken.isNotBlank() && cloudflareAccountId.isNotBlank()
        else -> keyFor(provider).isNotBlank()
    }

    fun availableCloudProviders(): Set<ProviderKind> = ProviderKind.entries
        .filter { it != ProviderKind.TERMUX_CLI && hasKeyFor(it) }
        .toSet()

    fun hasAnyApiKey(): Boolean = availableCloudProviders().isNotEmpty()

    /** Parses KEY=VALUE lines (like .env) into the encrypted vault. Returns count of keys updated. */
    fun importEnvText(raw: String): Int {
        var count = 0
        raw.lineSequence().forEach { line ->
            val clean = line.trim()
            if (clean.isEmpty() || clean.startsWith("#") || "=" !in clean) return@forEach
            val k = clean.substringBefore("=").trim().uppercase()
            val v = clean.substringAfter("=").trim().trim('"', '\'')
            if (v.isEmpty()) return@forEach
            when (k) {
                "GEMINI_API_KEY", "GOOGLE_API_KEY" -> { geminiApiKey = v; count++ }
                "OPENROUTER_API_KEY" -> { openRouterApiKey = v; count++ }
                "GROQ_API_KEY" -> { groqApiKey = v; count++ }
                "MISTRAL_API_KEY" -> { mistralApiKey = v; count++ }
                "CHUTES_API_KEY" -> { chutesApiKey = v; count++ }
                "COHERE_API_KEY" -> { cohereApiKey = v; count++ }
                "CLOUDFLARE_API_TOKEN", "CF_API_TOKEN" -> { cloudflareApiToken = v; count++ }
                "CLOUDFLARE_ACCOUNT_ID", "CF_ACCOUNT_ID" -> { cloudflareAccountId = v; count++ }
                "TERMUX_BRIDGE_TOKEN", "VOLE_SECRET" -> { termuxSecret = v; count++ }
            }
        }
        return count
    }

    companion object {
        private const val KEY_GEMINI = "gemini_api_key"
        private const val KEY_OPENROUTER = "openrouter_api_key"
        private const val KEY_GROQ = "groq_api_key"
        private const val KEY_MISTRAL = "mistral_api_key"
        private const val KEY_CHUTES = "chutes_api_key"
        private const val KEY_COHERE = "cohere_api_key"
        private const val KEY_CLOUDFLARE_TOKEN = "cloudflare_api_token"
        private const val KEY_CLOUDFLARE_ACCOUNT = "cloudflare_account_id"
        private const val KEY_TERMUX_SECRET = "termux_hmac_secret"
        private const val KEY_TERMUX_PORT = "termux_port"
        private const val KEY_THEME_MODE = "theme_mode"
    }
}
