package com.aarush.vole

import com.aarush.vole.data.security.EnvImportParser
import com.aarush.vole.data.security.KeyDiffStatus
import com.aarush.vole.data.security.VaultStore
import org.junit.Assert.*
import org.junit.Test
import java.nio.charset.Charset

class EnvImportParserTest {
    @Test
    fun decodesUtf8Utf16LeUtf16BeAndRejectsBinaryNulAndBlank() {
        val sample = "GEMINI_API_KEY=AIzaSyTest1234567890"

        val utf8Bytes = ("\uFEFF$sample").toByteArray(Charsets.UTF_8)
        assertEquals(sample, EnvImportParser.decodeTextBytes(utf8Bytes).getOrThrow())

        val utf16LeBytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            sample.toByteArray(Charset.forName("UTF-16LE"))
        assertEquals(sample, EnvImportParser.decodeTextBytes(utf16LeBytes).getOrThrow())

        val utf16BeBytes = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) +
            sample.toByteArray(Charset.forName("UTF-16BE"))
        assertEquals(sample, EnvImportParser.decodeTextBytes(utf16BeBytes).getOrThrow())

        val binBytes = byteArrayOf(0x41, 0x00, 0x42, 0x00)
        assertTrue(EnvImportParser.decodeTextBytes(binBytes).isFailure)
        assertTrue(EnvImportParser.decodeTextBytes("   \r\n  ".toByteArray()).isFailure)
        assertTrue(EnvImportParser.decodeTextBytes(ByteArray(EnvImportParser.MAX_ENV_FILE_BYTES + 1) { 65 }).isFailure)
    }

    @Test
    fun parsesCrlfExportColonQuotedHashBearerAndLastWinsDuplicates() {
        val raw = "\uFEFF" + listOf(
            "# Notes export",
            "export GEMINI_API_KEY=\"AIzaFirstKey123456789\"",
            "GEMINI_API_KEY: AIzaSecondWins987654 # unquoted comment",
            "OPENROUTER_API_KEY: Bearer sk-or-v1-abc1234567890\t# tab comment",
            "GROQ_API_KEY='gsk_quoted#hashinside1234'",
            "COHERE_API_KEY=cohere_secret_1234567890abcdef",
            "CLOUDFLARE_API_TOKEN=Bearer cf_token_1234567890abcdef",
            "0123456789abcdef0123456789abcdef",
            "unrecognized line here"
        ).joinToString("\r\n")

        val current = mapOf(
            VaultStore.SLOT_GEMINI to "AIzaOldDifferent111111",
            VaultStore.SLOT_COHERE to "cohere_secret_1234567890abcdef"
        )
        val batch = EnvImportParser.parse(raw, current)
        assertEquals(1, batch.unrecognizedCount)

        val bySlot = batch.items.associateBy { it.slot }
        assertEquals("AIzaSecondWins987654", bySlot[VaultStore.SLOT_GEMINI]?.value)
        assertEquals(KeyDiffStatus.OVERWRITE, bySlot[VaultStore.SLOT_GEMINI]?.diffStatus)

        assertEquals("sk-or-v1-abc1234567890", bySlot[VaultStore.SLOT_OPENROUTER]?.value)
        assertEquals(KeyDiffStatus.NEW, bySlot[VaultStore.SLOT_OPENROUTER]?.diffStatus)

        assertEquals("gsk_quoted#hashinside1234", bySlot[VaultStore.SLOT_GROQ]?.value)
        assertEquals(KeyDiffStatus.UNCHANGED, bySlot[VaultStore.SLOT_COHERE]?.diffStatus)
        assertEquals("cf_token_1234567890abcdef", bySlot[VaultStore.SLOT_CF_TOKEN]?.value)
        assertEquals("0123456789abcdef0123456789abcdef", bySlot[VaultStore.SLOT_CF_ACCOUNT]?.value)

        // Masking & non-leaking toString
        assertEquals("AIza••••7654", EnvImportParser.maskSecret("AIzaSecondWins987654"))
        assertEquals("••••", EnvImportParser.maskSecret("short"))
        assertFalse(bySlot[VaultStore.SLOT_GEMINI].toString().contains("SecondWins"))
    }
}
