package com.aarush.vole

import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.engine.LlmClients
import org.junit.Assert.assertEquals
import org.junit.Test

class LlmClientsNormalizationTest {
    @Test
    fun retiredModelsAutoMigrateToLiveDec2026Endpoints() {
        assertEquals("gemini-3.5-flash-lite", LlmClients.normalizeModelId(ProviderKind.GEMINI_FREE, "gemini-2.5-flash-lite"))
        assertEquals("gemini-3.5-flash-lite", LlmClients.normalizeModelId(ProviderKind.GEMINI_FREE, "models/gemini-2.5-flash"))
        assertEquals("openrouter/free", LlmClients.normalizeModelId(ProviderKind.OPENROUTER_FREE, "deepseek/deepseek-r1:free"))
        assertEquals("openrouter/free", LlmClients.normalizeModelId(ProviderKind.OPENROUTER_FREE, "meta-llama/llama-3.3-70b-instruct:free"))
        assertEquals("Qwen/Qwen3.8-27B-TEE", LlmClients.normalizeModelId(ProviderKind.CHUTES_FREE, "deepseek-ai/DeepSeek-R1"))
    }
}
