package com.aarush.vole.engine

import com.aarush.vole.data.db.ProviderKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

sealed interface KeyCheckResult {
    data class Valid(val latencyMs: Long) : KeyCheckResult
    data class InvalidKey(val httpCode: Int, val latencyMs: Long) : KeyCheckResult
    data class RateLimited(val latencyMs: Long) : KeyCheckResult
    data class NetworkError(val message: String) : KeyCheckResult
    data class UnexpectedStatus(val httpCode: Int) : KeyCheckResult
}

/**
 * Verifies API keys via zero-token GET /models endpoints (5s connect/read timeout)
 * without burning completion quota or logging secrets/headers.
 */
class ProviderKeyValidator(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()
) {
    suspend fun verify(
        provider: ProviderKind,
        rawApiKey: String
    ): KeyCheckResult = withContext(Dispatchers.IO) {
        if (provider == ProviderKind.TERMUX_CLI) {
            return@withContext KeyCheckResult.NetworkError("Termux bridge uses Control → Ping.")
        }
        val clean = LlmClients.sanitizeHeaderSecret(rawApiKey)
        if (clean == null) {
            return@withContext KeyCheckResult.InvalidKey(httpCode = 400, latencyMs = 0L)
        }
        if (clean.isBlank()) {
            return@withContext KeyCheckResult.InvalidKey(httpCode = 401, latencyMs = 0L)
        }

        val url = endpointFor(provider)
        val reqBuilder = Request.Builder().url(url).get()
        if (provider == ProviderKind.GEMINI_FREE) {
            reqBuilder.header("x-goog-api-key", clean)
        } else {
            reqBuilder.header("Authorization", "Bearer $clean")
        }

        val startNs = System.nanoTime()
        runCatching {
            http.newCall(reqBuilder.build()).execute().use { resp ->
                val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(0L)
                when (resp.code) {
                    in 200..299 -> KeyCheckResult.Valid(latencyMs)
                    401, 403 -> KeyCheckResult.InvalidKey(resp.code, latencyMs)
                    429 -> KeyCheckResult.RateLimited(latencyMs)
                    else -> KeyCheckResult.UnexpectedStatus(resp.code)
                }
            }
        }.getOrElse { err ->
            val msg = err.javaClass.simpleName.ifBlank { "Network error" }
            KeyCheckResult.NetworkError(err.message?.takeIf { it.isNotBlank() && !it.contains(clean) } ?: msg)
        }
    }

    companion object {
        fun endpointFor(provider: ProviderKind): String = when (provider) {
            ProviderKind.GEMINI_FREE -> "https://generativelanguage.googleapis.com/v1beta/models"
            ProviderKind.OPENROUTER_FREE -> "https://openrouter.ai/api/v1/models"
            ProviderKind.GROQ_FREE -> "https://api.groq.com/openai/v1/models"
            ProviderKind.MISTRAL_FREE -> "https://api.mistral.ai/v1/models"
            ProviderKind.CHUTES_FREE -> "https://llm.chutes.ai/v1/models"
            ProviderKind.COHERE_FREE -> "https://api.cohere.com/compatibility/v1/models"
            ProviderKind.CLOUDFLARE_FREE -> "https://api.cloudflare.com/client/v4/user/tokens/verify"
            ProviderKind.TERMUX_CLI -> ""
        }
    }
}
