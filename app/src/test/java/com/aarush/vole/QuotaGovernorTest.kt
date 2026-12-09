package com.aarush.vole

import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.engine.QuotaGovernor
import com.aarush.vole.engine.RouteDecision
import org.junit.Assert.*
import org.junit.Test

class QuotaGovernorTest {
    private val governor = QuotaGovernor()

    @Test
    fun openRouterOverflowsToGeminiAt50Cap() {
        val route = governor.decideRoute(
            requestedProvider = ProviderKind.OPENROUTER_FREE,
            requestedModel = "openrouter/free",
            openRouterToday = 50,
            openRouterMinute = 0,
            geminiToday = 12,
            geminiMinute = 1,
            hasGeminiKey = true,
            hasOpenRouterKey = true
        )
        assertTrue(route is RouteDecision.Proceed)
        val ok = route as RouteDecision.Proceed
        assertEquals(ProviderKind.GEMINI_FREE, ok.provider)
        assertTrue(ok.switchedFromFallback)
    }

    @Test
    fun openRouterWarnsNearSoftCap() {
        val route = governor.decideRoute(
            requestedProvider = ProviderKind.OPENROUTER_FREE,
            requestedModel = "openrouter/free",
            openRouterToday = 46,
            openRouterMinute = 1,
            geminiToday = 0,
            geminiMinute = 0,
            hasGeminiKey = true,
            hasOpenRouterKey = true
        ) as RouteDecision.Proceed
        assertEquals(ProviderKind.OPENROUTER_FREE, route.provider)
        assertNotNull(route.advisory)
    }

    @Test
    fun geminiMinuteCapReturnsBackoff() {
        val route = governor.decideRoute(
            requestedProvider = ProviderKind.GEMINI_FREE,
            requestedModel = "gemini-3.5-flash-lite",
            openRouterToday = 0,
            openRouterMinute = 0,
            geminiToday = 20,
            geminiMinute = 10,
            hasGeminiKey = true,
            hasOpenRouterKey = false
        )
        assertTrue(route is RouteDecision.Backoff)
    }

    @Test
    fun multiRouterFailsOverToGroqWhenGeminiAndOpenRouterCapped() {
        val route = governor.decideMultiRoute(
            requestedProvider = ProviderKind.OPENROUTER_FREE,
            requestedModel = "openrouter/free",
            dailyCounts = mapOf(
                ProviderKind.OPENROUTER_FREE to 50,
                ProviderKind.GEMINI_FREE to 250,
                ProviderKind.GROQ_FREE to 12
            ),
            minuteCounts = mapOf(ProviderKind.GROQ_FREE to 1),
            availableProviders = setOf(
                ProviderKind.OPENROUTER_FREE,
                ProviderKind.GEMINI_FREE,
                ProviderKind.GROQ_FREE,
                ProviderKind.MISTRAL_FREE
            )
        ) as RouteDecision.Proceed
        assertEquals(ProviderKind.GROQ_FREE, route.provider)
        assertTrue(route.switchedFromFallback)
    }

    @Test
    fun runtimeFailoverNeverIncludesTermuxCliOrCappedProviders() {
        val candidates = governor.runtimeFailoverCandidates(
            failedProvider = ProviderKind.GEMINI_FREE,
            availableProviders = setOf(
                ProviderKind.GEMINI_FREE,
                ProviderKind.TERMUX_CLI,
                ProviderKind.OPENROUTER_FREE,
                ProviderKind.GROQ_FREE
            ),
            dailyCounts = mapOf(ProviderKind.OPENROUTER_FREE to 50, ProviderKind.GROQ_FREE to 3),
            minuteCounts = mapOf(ProviderKind.GROQ_FREE to 1)
        )
        assertFalse(ProviderKind.TERMUX_CLI in candidates)
        assertFalse(ProviderKind.OPENROUTER_FREE in candidates)
        assertTrue(ProviderKind.GROQ_FREE in candidates)
    }
}
