package com.aarush.vole.engine

import com.aarush.vole.data.db.ProviderKind

data class ProviderQuotaConfig(
    val dailyCap: Int,
    val rpmCap: Int,
    val softReserve: Int,
    val defaultModel: String,
    val fallbackModels: List<String>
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
 * Enforces OpenRouter's 50 req/day free ceiling and Gemini Free Tier RPM/RPD limits.
 * Automatically overflows OpenRouter traffic to Gemini Free Tier before hitting 50/50.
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
        if (requestedProvider == ProviderKind.TERMUX_CLI) {
            return RouteDecision.Proceed(ProviderKind.TERMUX_CLI, requestedModel)
        }

        if (requestedProvider == ProviderKind.OPENROUTER_FREE) {
            val orHardLimit = openRouterConfig.dailyCap
            val orSoftLimit = (orHardLimit - openRouterConfig.softReserve).coerceAtLeast(1)

            if (hasOpenRouterKey && openRouterToday < orHardLimit && openRouterMinute < openRouterConfig.rpmCap) {
                val note = if (openRouterToday >= orSoftLimit) {
                    "OpenRouter free quota at $openRouterToday/$orHardLimit today; batching aggressively."
                } else null
                return RouteDecision.Proceed(ProviderKind.OPENROUTER_FREE, requestedModel.ifBlank { openRouterConfig.defaultModel }, advisory = note)
            }

            // Overflow cleanly to Gemini Free Tier when OpenRouter hits its 50/day cap.
            if (hasGeminiKey && geminiToday < geminiConfig.dailyCap && geminiMinute < geminiConfig.rpmCap) {
                return RouteDecision.Proceed(
                    provider = ProviderKind.GEMINI_FREE,
                    modelId = geminiConfig.defaultModel,
                    switchedFromFallback = true,
                    advisory = "OpenRouter free quota reached ($openRouterToday/$orHardLimit); routed to Gemini Free Tier."
                )
            }
            if (openRouterToday < orHardLimit && openRouterMinute >= openRouterConfig.rpmCap) {
                return RouteDecision.Backoff(6_000L, "OpenRouter per-minute rate limit reached. Wait a few seconds and send again.")
            }
            return RouteDecision.Exhausted("OpenRouter daily cap ($orHardLimit/day) reached and Gemini fallback unavailable.")
        }

        // GEMINI_FREE primary path
        if (hasGeminiKey && geminiToday < geminiConfig.dailyCap) {
            if (geminiMinute < geminiConfig.rpmCap) {
                val model = requestedModel.ifBlank { geminiConfig.defaultModel }
                return RouteDecision.Proceed(ProviderKind.GEMINI_FREE, model)
            }
            // If primary Gemini model hits RPM, step down to flash-lite or wait briefly.
            return RouteDecision.Backoff(4_500L, "Gemini free RPM cap (${geminiConfig.rpmCap}/min) hit. Wait a few seconds and send again.")
        }

        if (hasOpenRouterKey && openRouterToday < openRouterConfig.dailyCap && openRouterMinute < openRouterConfig.rpmCap) {
            return RouteDecision.Proceed(
                provider = ProviderKind.OPENROUTER_FREE,
                modelId = openRouterConfig.defaultModel,
                switchedFromFallback = true,
                advisory = "Gemini free quota saturated; fell back to OpenRouter (${openRouterToday}/${openRouterConfig.dailyCap})."
            )
        }
        return RouteDecision.Exhausted("Both Gemini and OpenRouter free quotas are exhausted for today.")
    }

    fun computeRetryDelayMs(attempt: Int, retryAfterHeaderSec: Long?): Long {
        if (retryAfterHeaderSec != null && retryAfterHeaderSec in 1..60) {
            return retryAfterHeaderSec * 1000L
        }
        val base = 1500L * (1L shl attempt.coerceIn(0, 4))
        return base.coerceAtMost(20_000L)
    }

    companion object {
        val OPENROUTER_FREE_DEFAULT = ProviderQuotaConfig(
            dailyCap = 50,
            rpmCap = 12,
            softReserve = 5,
            defaultModel = "deepseek/deepseek-r1:free",
            fallbackModels = listOf(
                "meta-llama/llama-3.3-70b-instruct:free",
                "qwen/qwen-2.5-coder-32b-instruct:free"
            )
        )

        val GEMINI_FREE_DEFAULT = ProviderQuotaConfig(
            dailyCap = 250,
            rpmCap = 10,
            softReserve = 20,
            defaultModel = "gemini-2.5-flash",
            fallbackModels = listOf("gemini-2.5-flash-lite")
        )
    }
}
