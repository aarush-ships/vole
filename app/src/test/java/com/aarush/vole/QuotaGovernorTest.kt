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
            requestedModel = "deepseek/deepseek-r1:free",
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
            requestedModel = "deepseek/deepseek-r1:free",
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
            requestedModel = "gemini-2.5-flash",
            openRouterToday = 0,
            openRouterMinute = 0,
            geminiToday = 20,
            geminiMinute = 10,
            hasGeminiKey = true,
            hasOpenRouterKey = false
        )
        assertTrue(route is RouteDecision.Backoff)
    }
}
