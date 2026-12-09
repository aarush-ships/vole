package com.aarush.vole.engine

import com.aarush.vole.data.db.ProviderKind

data class ModelOption(
    val id: String,
    val label: String,
    val note: String
)

data class ProviderQuotaConfig(
    val dailyCap: Int,
    val rpmCap: Int,
    val softReserve: Int,
    val defaultModel: String,
    val fallbackModels: List<String> = emptyList()
)

data class QuotaSnapshot(
    val provider: ProviderKind,
    val usedToday: Int,
    val dailyCap: Int,
    val usedThisMinute: Int,
    val rpmCap: Int
) {
    val remainingToday: Int get() = (dailyCap - usedToday).coerceAtLeast(0)
    val utilization: Float get() = if (dailyCap <= 0) 1f else (usedToday.toFloat() / dailyCap).coerceIn(0f, 1f)
}

sealed class RouteDecision {
    data class Proceed(
        val provider: ProviderKind,
        val modelId: String,
        val switchedFromFallback: Boolean = false,
        val advisory: String? = null
    ) : RouteDecision()

    data class Backoff(val retryAfterMs: Long, val reason: String) : RouteDecision()
    data class Exhausted(val reason: String) : RouteDecision()
}

/**
 * Multi-provider free-tier Auto-Router:
 * Enforces OpenRouter's 50 req/day ceiling, Gemini Free Tier RPM/RPD limits, and
 * automatically fails over across Groq, Mistral, Chutes, Cohere, and Cloudflare Workers AI.
 */
class QuotaGovernor(
    private val openRouterConfig: ProviderQuotaConfig = OPENROUTER_FREE_DEFAULT,
    private val geminiConfig: ProviderQuotaConfig = GEMINI_FREE_DEFAULT
) {
    fun decideRoute(
        requestedProvider: ProviderKind,
        requestedModel: String,
        openRouterToday: Int,
        openRouterMinute: Int,
        geminiToday: Int,
        geminiMinute: Int,
        hasGeminiKey: Boolean,
        hasOpenRouterKey: Boolean
    ): RouteDecision {
        val available = buildSet {
            if (hasGeminiKey) add(ProviderKind.GEMINI_FREE)
            if (hasOpenRouterKey) add(ProviderKind.OPENROUTER_FREE)
        }
        return decideMultiRoute(
            requestedProvider = requestedProvider,
            requestedModel = requestedModel,
            dailyCounts = mapOf(
                ProviderKind.OPENROUTER_FREE to openRouterToday,
                ProviderKind.GEMINI_FREE to geminiToday
            ),
            minuteCounts = mapOf(
                ProviderKind.OPENROUTER_FREE to openRouterMinute,
                ProviderKind.GEMINI_FREE to geminiMinute
            ),
            availableProviders = available
        )
    }

    fun decideMultiRoute(
        requestedProvider: ProviderKind,
        requestedModel: String,
        dailyCounts: Map<ProviderKind, Int>,
        minuteCounts: Map<ProviderKind, Int>,
        availableProviders: Set<ProviderKind>
    ): RouteDecision {
        if (requestedProvider == ProviderKind.TERMUX_CLI) {
            return RouteDecision.Proceed(ProviderKind.TERMUX_CLI, requestedModel)
        }

        val primaryCfg = configFor(requestedProvider)
        val primaryToday = dailyCounts[requestedProvider] ?: 0
        val primaryMinute = minuteCounts[requestedProvider] ?: 0
        val primarySoft = (primaryCfg.dailyCap - primaryCfg.softReserve).coerceAtLeast(1)
        val normalizedModel = LlmClients.normalizeModelId(requestedProvider, requestedModel)

        if (requestedProvider in availableProviders &&
            primaryToday < primaryCfg.dailyCap &&
            primaryMinute < primaryCfg.rpmCap
        ) {
            val note = if (primaryCfg.softReserve > 0 && primaryToday >= primarySoft) {
                "${labelFor(requestedProvider)} free quota at $primaryToday/${primaryCfg.dailyCap} today; batching aggressively."
            } else null
            return RouteDecision.Proceed(
                provider = requestedProvider,
                modelId = normalizedModel,
                advisory = note
            )
        }

        var rpmLimitedCandidate: Pair<ProviderKind, ProviderQuotaConfig>? = null
        for (candidate in FAILOVER_ORDER) {
            if (candidate == requestedProvider || candidate !in availableProviders) continue
            val cfg = configFor(candidate)
            val usedDay = dailyCounts[candidate] ?: 0
            val usedMin = minuteCounts[candidate] ?: 0
            if (usedDay < cfg.dailyCap) {
                if (usedMin < cfg.rpmCap) {
                    val reasonLabel = when {
                        requestedProvider !in availableProviders -> "${labelFor(requestedProvider)} key not configured"
                        primaryToday >= primaryCfg.dailyCap -> "${labelFor(requestedProvider)} daily cap reached ($primaryToday/${primaryCfg.dailyCap})"
                        else -> "${labelFor(requestedProvider)} per-minute cap reached ($primaryMinute/${primaryCfg.rpmCap})"
                    }
                    return RouteDecision.Proceed(
                        provider = candidate,
                        modelId = cfg.defaultModel,
                        switchedFromFallback = true,
                        advisory = "$reasonLabel; routed to ${labelFor(candidate)}."
                    )
                } else if (rpmLimitedCandidate == null) {
                    rpmLimitedCandidate = candidate to cfg
                }
            }
        }

        if (requestedProvider in availableProviders &&
            primaryToday < primaryCfg.dailyCap &&
            primaryMinute >= primaryCfg.rpmCap
        ) {
            return RouteDecision.Backoff(5_000L, "${labelFor(requestedProvider)} per-minute cap (${primaryCfg.rpmCap}/min) reached. Wait a few seconds and send again.")
        }

        if (rpmLimitedCandidate != null) {
            val (cand, cfg) = rpmLimitedCandidate
            return RouteDecision.Backoff(5_000L, "${labelFor(cand)} per-minute cap (${cfg.rpmCap}/min) reached. Wait a few seconds and send again.")
        }

        return RouteDecision.Exhausted("No configured cloud provider has remaining free quota right now.")
    }

    fun runtimeFailoverCandidates(
        failedProvider: ProviderKind,
        availableProviders: Set<ProviderKind>,
        dailyCounts: Map<ProviderKind, Int> = emptyMap(),
        minuteCounts: Map<ProviderKind, Int> = emptyMap()
    ): List<ProviderKind> {
        if (failedProvider == ProviderKind.TERMUX_CLI) return emptyList()
        return FAILOVER_ORDER.filter { candidate ->
            if (candidate == failedProvider || candidate !in availableProviders) return@filter false
            val cfg = configFor(candidate)
            (dailyCounts[candidate] ?: 0) < cfg.dailyCap && (minuteCounts[candidate] ?: 0) < cfg.rpmCap
        }
    }

    fun configFor(provider: ProviderKind): ProviderQuotaConfig = when (provider) {
        ProviderKind.OPENROUTER_FREE -> openRouterConfig
        ProviderKind.GEMINI_FREE -> geminiConfig
        ProviderKind.GROQ_FREE -> GROQ_FREE_DEFAULT
        ProviderKind.MISTRAL_FREE -> MISTRAL_FREE_DEFAULT
        ProviderKind.CHUTES_FREE -> CHUTES_FREE_DEFAULT
        ProviderKind.COHERE_FREE -> COHERE_FREE_DEFAULT
        ProviderKind.CLOUDFLARE_FREE -> CLOUDFLARE_FREE_DEFAULT
        ProviderKind.TERMUX_CLI -> ProviderQuotaConfig(10_000, 120, 0, "crush")
    }

    fun computeRetryDelayMs(attempt: Int, retryAfterHeaderSec: Long?): Long {
        if (retryAfterHeaderSec != null && retryAfterHeaderSec > 0L) {
            return retryAfterHeaderSec.coerceAtMost(60L) * 1000L
        }
        val base = 1500L * (1L shl attempt.coerceIn(0, 4))
        return base.coerceAtMost(20_000L)
    }

    companion object {
        val FAILOVER_ORDER = listOf(
            ProviderKind.GEMINI_FREE,
            ProviderKind.GROQ_FREE,
            ProviderKind.OPENROUTER_FREE,
            ProviderKind.MISTRAL_FREE,
            ProviderKind.CHUTES_FREE,
            ProviderKind.COHERE_FREE,
            ProviderKind.CLOUDFLARE_FREE
        )

        fun labelFor(provider: ProviderKind): String = when (provider) {
            ProviderKind.GEMINI_FREE -> "Gemini"
            ProviderKind.OPENROUTER_FREE -> "OpenRouter"
            ProviderKind.GROQ_FREE -> "Groq"
            ProviderKind.MISTRAL_FREE -> "Mistral"
            ProviderKind.CHUTES_FREE -> "Chutes"
            ProviderKind.COHERE_FREE -> "Cohere"
            ProviderKind.CLOUDFLARE_FREE -> "Cloudflare"
            ProviderKind.TERMUX_CLI -> "Termux CLI"
        }

        fun modelsFor(provider: ProviderKind): List<ModelOption> = when (provider) {
            ProviderKind.GEMINI_FREE -> listOf(
                ModelOption("gemini-3.5-flash-lite", "Gemini 3.5 Flash-Lite", "Fastest · 1M ctx · default free tier"),
                ModelOption("gemini-3.6-flash", "Gemini 3.6 Flash", "Balanced coding & agentic reasoning"),
                ModelOption("gemini-3.8-flash", "Gemini 3.8 Flash", "Flagship Flash for complex workflows")
            )
            ProviderKind.OPENROUTER_FREE -> listOf(
                ModelOption("openrouter/free", "OpenRouter Free Auto-Router", "Never 404s · auto-picks live $0 model"),
                ModelOption("nvidia/nemotron-3-ultra-550b-a55b:free", "Nemotron 3 Ultra (free)", "550B MoE · 1M ctx · deep reasoning"),
                ModelOption("google/gemma-4-31b-it:free", "Gemma 4 31B (free)", "262K ctx · multimodal & tools"),
                ModelOption("nvidia/nemotron-3.5-super-vl:free", "Nemotron 3.5 Super VL (free)", "1M ctx · vision & documents")
            )
            ProviderKind.GROQ_FREE -> listOf(
                ModelOption("llama-3.3-70b-versatile", "Llama 3.3 70B Versatile", "280 tok/s · 131K ctx · production"),
                ModelOption("llama-3.1-8b-instant", "Llama 3.1 8B Instant", "560 tok/s · ultra-low latency"),
                ModelOption("openai/gpt-oss-120b", "GPT-OSS 120B", "500 tok/s · reasoning & code")
            )
            ProviderKind.MISTRAL_FREE -> listOf(
                ModelOption("mistral-small-latest", "Mistral Small 4 (latest)", "Fast hybrid instruct + coding"),
                ModelOption("mistral-large-latest", "Mistral Large 4 (latest)", "Flagship agentic coding & analysis")
            )
            ProviderKind.CHUTES_FREE -> listOf(
                ModelOption("Qwen/Qwen3.8-27B-TEE", "Qwen 3.8 27B TEE", "Confidential compute · fast agent"),
                ModelOption("moonshotai/Kimi-K2.6-TEE", "Kimi K2.6 TEE", "262K ctx · deep coding & planning"),
                ModelOption("Qwen/Qwen4-Max", "Qwen 4 Max", "1M ctx · flagship reasoning")
            )
            ProviderKind.COHERE_FREE -> listOf(
                ModelOption("command-a-plus-05-2026", "Command A+ (05-2026)", "128K ctx · agentic + vision"),
                ModelOption("command-a-03-2025", "Command A (03-2025)", "Reliable RAG & structured output")
            )
            ProviderKind.CLOUDFLARE_FREE -> listOf(
                ModelOption("@cf/meta/llama-3.3-70b-instruct-fp8-fast", "Llama 3.3 70B FP8 Fast", "Zero data retention · function calling"),
                ModelOption("@cf/meta/llama-3.1-8b-instruct-fast", "Llama 3.1 8B Fast", "Lightweight edge inference")
            )
            ProviderKind.TERMUX_CLI -> listOf(
                ModelOption("crush", "Termux CLI", "Local bridge command mode")
            )
        }

        fun defaultModelFor(provider: ProviderKind): String = when (provider) {
            ProviderKind.GEMINI_FREE -> GEMINI_FREE_DEFAULT.defaultModel
            ProviderKind.OPENROUTER_FREE -> OPENROUTER_FREE_DEFAULT.defaultModel
            ProviderKind.GROQ_FREE -> GROQ_FREE_DEFAULT.defaultModel
            ProviderKind.MISTRAL_FREE -> MISTRAL_FREE_DEFAULT.defaultModel
            ProviderKind.CHUTES_FREE -> CHUTES_FREE_DEFAULT.defaultModel
            ProviderKind.COHERE_FREE -> COHERE_FREE_DEFAULT.defaultModel
            ProviderKind.CLOUDFLARE_FREE -> CLOUDFLARE_FREE_DEFAULT.defaultModel
            ProviderKind.TERMUX_CLI -> "crush"
        }

        val OPENROUTER_FREE_DEFAULT = ProviderQuotaConfig(
            dailyCap = 50,
            rpmCap = 12,
            softReserve = 5,
            defaultModel = "openrouter/free",
            fallbackModels = listOf(
                "nvidia/nemotron-3-ultra-550b-a55b:free",
                "google/gemma-4-31b-it:free"
            )
        )

        val GEMINI_FREE_DEFAULT = ProviderQuotaConfig(
            dailyCap = 250,
            rpmCap = 10,
            softReserve = 20,
            defaultModel = "gemini-3.5-flash-lite",
            fallbackModels = listOf("gemini-3.6-flash")
        )

        val GROQ_FREE_DEFAULT = ProviderQuotaConfig(
            dailyCap = 1000,
            rpmCap = 30,
            softReserve = 50,
            defaultModel = "llama-3.3-70b-versatile",
            fallbackModels = listOf("llama-3.1-8b-instant")
        )

        val MISTRAL_FREE_DEFAULT = ProviderQuotaConfig(
            dailyCap = 500,
            rpmCap = 15,
            softReserve = 25,
            defaultModel = "mistral-small-latest"
        )

        val CHUTES_FREE_DEFAULT = ProviderQuotaConfig(
            dailyCap = 500,
            rpmCap = 20,
            softReserve = 25,
            defaultModel = "Qwen/Qwen3.8-27B-TEE",
            fallbackModels = listOf("moonshotai/Kimi-K2.6-TEE")
        )

        val COHERE_FREE_DEFAULT = ProviderQuotaConfig(
            dailyCap = 100,
            rpmCap = 10,
            softReserve = 10,
            defaultModel = "command-a-plus-05-2026",
            fallbackModels = listOf("command-a-03-2025")
        )

        val CLOUDFLARE_FREE_DEFAULT = ProviderQuotaConfig(
            dailyCap = 400,
            rpmCap = 20,
            softReserve = 20,
            defaultModel = "@cf/meta/llama-3.3-70b-instruct-fp8-fast",
            fallbackModels = listOf("@cf/meta/llama-3.1-8b-instruct-fast")
        )
    }
}
