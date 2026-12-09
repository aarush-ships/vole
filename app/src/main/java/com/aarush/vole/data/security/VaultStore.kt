package com.aarush.vole.data.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.aarush.vole.BuildConfig
import com.aarush.vole.data.db.ProviderKind
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore

data class SmartImportResult(
    val sortedLabels: List<String>,
    val unrecognizedLines: Int
)

class VaultStore(ctx: Context) {
    private val appCtx = ctx.applicationContext
    private val prefs: SharedPreferences
    var recoveredFromCorruption: Boolean = false
        private set

    init {
        prefs = openEncryptedPrefsOrReset(appCtx)
    }

    private fun openEncryptedPrefsOrReset(ctx: Context): SharedPreferences {
        fun createPrefs(): SharedPreferences {
            val masterKey = MasterKey.Builder(ctx)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            return EncryptedSharedPreferences.create(
                ctx,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }

        return try {
            createPrefs()
        } catch (_: GeneralSecurityException) {
            wipeCorruptVault(ctx)
            recoveredFromCorruption = true
            createPrefs()
        } catch (_: IOException) {
            wipeCorruptVault(ctx)
            recoveredFromCorruption = true
            createPrefs()
        }
    }

    private fun wipeCorruptVault(ctx: Context) {
        runCatching { ctx.deleteSharedPreferences(PREFS_NAME) }
        runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            if (ks.containsAlias(MasterKey.DEFAULT_MASTER_KEY_ALIAS)) {
                ks.deleteEntry(MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            }
        }
    }

    private fun readOrDefault(prefKey: String, buildDefault: String): String {
        if (prefs.contains(prefKey)) {
            return prefs.getString(prefKey, "").orEmpty()
        }
        return buildDefault
    }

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
        get() = prefs.getInt(KEY_TERMUX_PORT, DEFAULT_TERMUX_PORT)
        set(value) = prefs.edit().putInt(KEY_TERMUX_PORT, value.coerceIn(1024, 65535)).apply()

    var themeMode: String
        get() = prefs.getString(KEY_THEME_MODE, "SYSTEM").orEmpty()
        set(value) = prefs.edit().putString(KEY_THEME_MODE, value).apply()

    var turboModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_TURBO_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_TURBO_MODE, value).apply()

    var hasSeededDefaults: Boolean
        get() = prefs.getBoolean(KEY_SEEDED_DEFAULTS, false)
        set(value) = prefs.edit().putBoolean(KEY_SEEDED_DEFAULTS, value).apply()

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

    /** Smartly classifies KEY=VALUE lines or raw keys by name & token signature, then saves into Vault. */
    fun smartImportEnv(raw: String): SmartImportResult {
        val (classified, unknownCount) = classifyAndSortEnv(raw)
        val labels = mutableListOf<String>()
        classified.forEach { (slot, value) ->
            when (slot) {
                SLOT_GEMINI -> { geminiApiKey = value; labels += "Gemini" }
                SLOT_OPENROUTER -> { openRouterApiKey = value; labels += "OpenRouter" }
                SLOT_GROQ -> { groqApiKey = value; labels += "Groq" }
                SLOT_MISTRAL -> { mistralApiKey = value; labels += "Mistral" }
                SLOT_CHUTES -> { chutesApiKey = value; labels += "Chutes" }
                SLOT_COHERE -> { cohereApiKey = value; labels += "Cohere" }
                SLOT_CF_TOKEN -> { cloudflareApiToken = value; labels += "Cloudflare Token" }
                SLOT_CF_ACCOUNT -> { cloudflareAccountId = value; labels += "Cloudflare Account" }
                SLOT_TERMUX -> { termuxSecret = value; labels += "Termux HMAC" }
                SLOT_TERMUX_PORT -> {
                    value.toIntOrNull()?.takeIf { it in 1024..65535 }?.let {
                        termuxPort = it
                        labels += "Termux Port"
                    }
                }
            }
        }
        return SmartImportResult(sortedLabels = labels, unrecognizedLines = unknownCount)
    }

    fun importEnvText(raw: String): Int = smartImportEnv(raw).sortedLabels.size

    companion object {
        private const val PREFS_NAME = "vole_vault_v1"

        const val SLOT_GEMINI = "GEMINI"
        const val SLOT_OPENROUTER = "OPENROUTER"
        const val SLOT_GROQ = "GROQ"
        const val SLOT_MISTRAL = "MISTRAL"
        const val SLOT_CHUTES = "CHUTES"
        const val SLOT_COHERE = "COHERE"
        const val SLOT_CF_TOKEN = "CLOUDFLARE_TOKEN"
        const val SLOT_CF_ACCOUNT = "CLOUDFLARE_ACCOUNT"
        const val SLOT_TERMUX = "TERMUX"
        const val SLOT_TERMUX_PORT = "TERMUX_PORT"
        const val DEFAULT_TERMUX_PORT = 8765

        private val HEX_64 = Regex("^[0-9a-fA-F]{64}$")
        private val HEX_32 = Regex("^[0-9a-fA-F]{32}$")

        fun classifyAndSortEnv(raw: String): Pair<Map<String, String>, Int> {
            val out = linkedMapOf<String, String>()
            var unknown = 0
            raw.removePrefix("\uFEFF").lineSequence().forEach { rawLine ->
                var clean = rawLine.trim().removePrefix("\uFEFF")
                if (clean.isEmpty() || clean.startsWith("#")) return@forEach
                if (clean.startsWith("export ")) clean = clean.removePrefix("export ").trim()

                val hasEq = "=" in clean
                val k = if (hasEq) clean.substringBefore("=").trim().uppercase() else ""
                val rawVal = if (hasEq) clean.substringAfter("=").trim() else clean
                val unquoted = if ((rawVal.startsWith("\"") && rawVal.endsWith("\"") && rawVal.length >= 2) ||
                    (rawVal.startsWith("'") && rawVal.endsWith("'") && rawVal.length >= 2)
                ) {
                    rawVal.substring(1, rawVal.length - 1).trim()
                } else {
                    rawVal.substringBefore(" #").substringBefore("\t#").trim().trim('"', '\'').trim()
                }
                if (unquoted.isEmpty()) return@forEach

                val slot = classifyEntry(k, unquoted)
                if (slot != null) {
                    out[slot] = unquoted
                } else {
                    unknown++
                }
            }
            return out to unknown
        }

        private fun classifyEntry(keyName: String, value: String): String? {
            when (keyName) {
                "GEMINI_API_KEY", "GOOGLE_API_KEY", "GOOGLE_AI_KEY" -> return SLOT_GEMINI
                "OPENROUTER_API_KEY", "OPENROUTER_KEY" -> return SLOT_OPENROUTER
                "GROQ_API_KEY", "GROQ_KEY" -> return SLOT_GROQ
                "MISTRAL_API_KEY", "MISTRAL_KEY" -> return SLOT_MISTRAL
                "CHUTES_API_KEY", "CHUTES_KEY" -> return SLOT_CHUTES
                "COHERE_API_KEY", "COHERE_KEY" -> return SLOT_COHERE
                "CLOUDFLARE_API_TOKEN", "CF_API_TOKEN", "CLOUDFLARE_KEY" -> return SLOT_CF_TOKEN
                "CLOUDFLARE_ACCOUNT_ID", "CF_ACCOUNT_ID" -> return SLOT_CF_ACCOUNT
                "TERMUX_BRIDGE_TOKEN", "TERMUX_HMAC_SECRET", "TERMUX_SECRET", "VOLE_SECRET" -> return SLOT_TERMUX
                "TERMUX_PORT", "VOLE_PORT" -> {
                    val port = value.toIntOrNull()
                    if (port != null && port in 1024..65535) return SLOT_TERMUX_PORT
                }
            }

            if (value.startsWith("AIza") || value.startsWith("AQ.A")) return SLOT_GEMINI
            if (value.startsWith("sk-or-v1-") || value.startsWith("sk-or-")) return SLOT_OPENROUTER
            if (value.startsWith("gsk_")) return SLOT_GROQ
            if (value.startsWith("mstrl_")) return SLOT_MISTRAL
            if (value.startsWith("cpk_")) return SLOT_CHUTES
            if (HEX_64.matches(value)) return SLOT_TERMUX
            if (HEX_32.matches(value)) return SLOT_CF_ACCOUNT

            if (keyName.contains("COHERE") && value.length >= 20) return SLOT_COHERE
            if ((keyName.contains("CLOUDFLARE") || keyName.startsWith("CF_")) && value.length >= 20) {
                return if (keyName.contains("ACCOUNT")) SLOT_CF_ACCOUNT else SLOT_CF_TOKEN
            }
            if (keyName.contains("TERMUX") && value.length >= 16) return SLOT_TERMUX
            return null
        }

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
        private const val KEY_TURBO_MODE = "turbo_mode_enabled"
        private const val KEY_SEEDED_DEFAULTS = "has_seeded_defaults_v1"
    }
}
