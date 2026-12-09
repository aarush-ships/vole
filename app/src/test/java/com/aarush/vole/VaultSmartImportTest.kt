package com.aarush.vole

import com.aarush.vole.data.security.VaultStore
import org.junit.Assert.assertEquals
import org.junit.Test

class VaultSmartImportTest {
    @Test
    fun sortsRawKeysAndCustomEnvNamesBySignature() {
        val sample = "\uFEFF" + """
            # Mixed raw keys and custom .env entries
            AQ.Ab8DummyGeminiToken1234567890 # inline comment
            MY_CUSTOM_ROUTER=sk-or-v1-dummyopenrouter1234567890
            export FAST_KEY="gsk_dummygroqkey1234567890"
            mstrl_dummymistralkey1234567890
            cpk_dummychuteskey1234567890
            0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef
            0123456789abcdef0123456789abcdef
            COHERE_API_KEY=dummycoherekey_1234567890abcdef
            CLOUDFLARE_API_TOKEN=dummycftoken_1234567890abcdef
        """.trimIndent()

        val (sorted, unknown) = VaultStore.classifyAndSortEnv(sample)
        assertEquals(0, unknown)
        assertEquals("AQ.Ab8DummyGeminiToken1234567890", sorted[VaultStore.SLOT_GEMINI])
        assertEquals("sk-or-v1-dummyopenrouter1234567890", sorted[VaultStore.SLOT_OPENROUTER])
        assertEquals("gsk_dummygroqkey1234567890", sorted[VaultStore.SLOT_GROQ])
        assertEquals("mstrl_dummymistralkey1234567890", sorted[VaultStore.SLOT_MISTRAL])
        assertEquals("cpk_dummychuteskey1234567890", sorted[VaultStore.SLOT_CHUTES])
        assertEquals(
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            sorted[VaultStore.SLOT_TERMUX]
        )
        assertEquals("0123456789abcdef0123456789abcdef", sorted[VaultStore.SLOT_CF_ACCOUNT])
        assertEquals("dummycoherekey_1234567890abcdef", sorted[VaultStore.SLOT_COHERE])
        assertEquals("dummycftoken_1234567890abcdef", sorted[VaultStore.SLOT_CF_TOKEN])
    }
}
