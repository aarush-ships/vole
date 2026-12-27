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

    fun currentSlotValues(): Map<String, String> = mapOf(
        SLOT_GEMINI to geminiApiKey,
        SLOT_OPENROUTER to openRouterApiKey,
        SLOT_GROQ to groqApiKey,
        SLOT_MISTRAL to mistralApiKey,
        SLOT_CHUTES to chutesApiKey,
        SLOT_COHERE to cohereApiKey,
        SLOT_CF_TOKEN to cloudflareApiToken,
        SLOT_CF_ACCOUNT to cloudflareAccountId,
        SLOT_TERMUX to termuxSecret,
        SLOT_TERMUX_PORT to termuxPort.toString()
    )

    fun applyParsedSlots(items: List<ParsedKeySlot>): List<String> {
        val labels = mutableListOf<String>()
        items.forEach { item ->
            when (item.slot) {
                SLOT_GEMINI -> { geminiApiKey = item.value; labels += item.label }
                SLOT_OPENROUTER -> { openRouterApiKey = item.value; labels += item.label }
                SLOT_GROQ -> { groqApiKey = item.value; labels += item.label }
                SLOT_MISTRAL -> { mistralApiKey = item.value; labels += item.label }
                SLOT_CHUTES -> { chutesApiKey = item.value; labels += item.label }
                SLOT_COHERE -> { cohereApiKey = item.value; labels += item.label }
                SLOT_CF_TOKEN -> { cloudflareApiToken = item.value; labels += item.label }
                SLOT_CF_ACCOUNT -> { cloudflareAccountId = item.value; labels += item.label }
                SLOT_TERMUX -> { termuxSecret = item.value; labels += item.label }
                SLOT_TERMUX_PORT -> {
                    item.value.toIntOrNull()?.takeIf { it in 1024..65535 }?.let {
                        termuxPort = it
                        labels += item.label
                    }
                }
            }
        }
        return labels
    }

    /** Smartly classifies KEY=VALUE lines or raw keys by name & token signature, then saves into Vault. */
    fun smartImportEnv(raw: String): SmartImportResult {
        val batch = EnvImportParser.parse(raw, currentSlotValues())
        val labels = applyParsedSlots(batch.items)
        return SmartImportResult(sortedLabels = labels, unrecognizedLines = batch.unrecognizedCount)
    }

    fun importEnvText(raw: String): Int = smartImportEnv(raw).sortedLabels.size

    fun saveVerificationMeta(provider: ProviderKind, status: String, latencyMs: Long?, verifiedAtMs: Long = System.currentTimeMillis()) {
        prefs.edit()
            .putString("verify_status_${provider.name}", status)
            .putLong("verify_ts_${provider.name}", verifiedAtMs)
            .putLong("verify_ms_${provider.name}", latencyMs ?: -1L)
            .apply()
    }

    fun getVerificationMeta(provider: ProviderKind): KeyVerifyMeta? {
        val status = prefs.getString("verify_status_${provider.name}", null) ?: return null
        val ts = prefs.getLong("verify_ts_${provider.name}", 0L)
        val ms = prefs.getLong("verify_ms_${provider.name}", -1L).takeIf { it >= 0L }
        return KeyVerifyMeta(status = status, lastVerifiedAtMs = ts, latencyMs = ms)
    }

    fun providerBadgeStates(): Map<ProviderKind, com.aarush.vole.ui.components.ProviderBadgeState> =
        ProviderKind.entries.associateWith { provider ->
            val hasKey = hasKeyFor(provider)
            val meta = getVerificationMeta(provider)
            com.aarush.vole.ui.components.ProviderBadgeState(
                hasKey = hasKey,
                verifiedLatencyMs = if (meta?.status == "OK") meta.latencyMs else null,
                statusCode = if (meta != null && meta.status != "OK") meta.status else null
            )
        }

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

        fun classifyAndSortEnv(raw: String): Pair<Map<String, String>, Int> {
            val batch = EnvImportParser.parse(raw)
            val map = linkedMapOf<String, String>()
            batch.items.forEach { map[it.slot] = it.value }
            return map to batch.unrecognizedCount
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

data class KeyVerifyMeta(
    val status: String,
    val lastVerifiedAtMs: Long,
    val latencyMs: Long? = null
)
