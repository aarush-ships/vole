package com.aarush.vole.data.security

import java.nio.charset.Charset

enum class KeyDiffStatus { NEW, OVERWRITE, UNCHANGED }

data class ParsedKeySlot(
    val slot: String,
    val label: String,
    val value: String,
    val maskedPreview: String,
    val diffStatus: KeyDiffStatus
) {
    // Never leak raw secret values into logs or stack traces.
    override fun toString(): String =
        "ParsedKeySlot(slot=$slot, label=$label, maskedPreview=$maskedPreview, diffStatus=$diffStatus)"
}

data class ParsedEnvBatch(
    val items: List<ParsedKeySlot>,
    val unrecognizedCount: Int
)

/**
 * Pure-Kotlin universal parser for .env, .env.local, and .txt key export files.
 * Supports UTF-8 / UTF-16 LE / UTF-16 BE BOMs, CRLF/LF, `export `, KEY=value, KEY: value,
 * inline unquoted `#` comments, leading `Bearer ` stripping, and diffing without exposing raw secrets.
 */
object EnvImportParser {
    const val MAX_ENV_FILE_BYTES = 64 * 1024

    private val HEX_64 = Regex("^[0-9a-fA-F]{64}$")
    private val HEX_32 = Regex("^[0-9a-fA-F]{32}$")
    private val COLON_KV_RE = Regex("^([A-Za-z_][A-Za-z0-9_.-]{1,40})\\s*:\\s*(.+)$")
    private val BEARER_RE = Regex("^bearer\\s+", RegexOption.IGNORE_CASE)

    fun decodeTextBytes(bytes: ByteArray, maxBytes: Int = MAX_ENV_FILE_BYTES): Result<String> {
        if (bytes.size > maxBytes) {
            return Result.failure(IllegalArgumentException("Selected file exceeds 64 KB safety limit."))
        }
        val decoded = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16LE"))
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16BE"))
            bytes.any { it == 0.toByte() } ->
                return Result.failure(IllegalArgumentException("Binary file detected. Select a plain-text .env or .txt file."))
            else ->
                String(bytes, Charsets.UTF_8)
        }.removePrefix("\uFEFF")

        if (decoded.isBlank()) {
            return Result.failure(IllegalArgumentException("Selected file is empty."))
        }
        return Result.success(decoded)
    }

    fun maskSecret(raw: String): String =
        if (raw.length >= 12) "${raw.take(4)}••••${raw.takeLast(4)}" else "••••"

    fun labelForSlot(slot: String): String = when (slot) {
        VaultStore.SLOT_GEMINI -> "Gemini"
        VaultStore.SLOT_OPENROUTER -> "OpenRouter"
        VaultStore.SLOT_GROQ -> "Groq"
        VaultStore.SLOT_MISTRAL -> "Mistral"
        VaultStore.SLOT_CHUTES -> "Chutes"
        VaultStore.SLOT_COHERE -> "Cohere"
        VaultStore.SLOT_CF_TOKEN -> "Cloudflare Token"
        VaultStore.SLOT_CF_ACCOUNT -> "Cloudflare Account"
        VaultStore.SLOT_TERMUX -> "Termux HMAC"
        VaultStore.SLOT_TERMUX_PORT -> "Termux Port"
        else -> slot
    }

    fun parse(raw: String, currentValues: Map<String, String> = emptyMap()): ParsedEnvBatch {
        val lastBySlot = linkedMapOf<String, String>()
        var unknown = 0

        val normalized = raw
            .removePrefix("\uFEFF")
            .replace("\r\n", "\n")
            .replace('\r', '\n')

        normalized.lineSequence().forEach { rawLine ->
            var clean = rawLine.trim().removePrefix("\uFEFF")
            if (clean.isEmpty() || clean.startsWith("#")) return@forEach
            if (clean.startsWith("export ")) clean = clean.removePrefix("export ").trim()

            val (keyName, rawVal) = extractKeyAndValue(clean)
            val cleanedVal = cleanValue(rawVal)
            if (cleanedVal.isEmpty()) return@forEach

            val slot = classifyEntry(keyName, cleanedVal)
            if (slot != null) {
                lastBySlot[slot] = cleanedVal
            } else {
                unknown++
            }
        }

        val items = lastBySlot.map { (slot, value) ->
            val existing = currentValues[slot].orEmpty().trim()
            val diff = when {
                existing.isEmpty() -> KeyDiffStatus.NEW
                existing == value -> KeyDiffStatus.UNCHANGED
                else -> KeyDiffStatus.OVERWRITE
            }
            ParsedKeySlot(
                slot = slot,
                label = labelForSlot(slot),
                value = value,
                maskedPreview = maskSecret(value),
                diffStatus = diff
            )
        }
        return ParsedEnvBatch(items = items, unrecognizedCount = unknown)
    }

    private fun extractKeyAndValue(line: String): Pair<String, String> {
        val eqIdx = line.indexOf('=')
        val colonMatch = COLON_KV_RE.matchEntire(line)
        return when {
            eqIdx > 0 && (colonMatch == null || eqIdx < colonMatch.groups[1]!!.range.last + 2) -> {
                line.substring(0, eqIdx).trim().uppercase() to line.substring(eqIdx + 1).trim()
            }
            colonMatch != null -> {
                val key = colonMatch.groupValues[1].trim().uppercase().replace('-', '_').replace('.', '_')
                val value = colonMatch.groupValues[2].trim()
                if (value.startsWith("//")) "" to line else key to value
            }
            else -> "" to line
        }
    }

    private fun cleanValue(rawVal: String): String {
        val trimmed = rawVal.trim()
        val unquoted = if (trimmed.length >= 2 &&
            ((trimmed.startsWith('"') && trimmed.endsWith('"')) || (trimmed.startsWith('\'') && trimmed.endsWith('\'')))
        ) {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            stripUnquotedInlineComment(trimmed).trim().trim('"', '\'').trim()
        }
        return unquoted.replace(BEARER_RE, "").trim()
    }

    private fun stripUnquotedInlineComment(input: String): String {
        var inSingle = false
        var inDouble = false
        for (i in input.indices) {
            val ch = input[i]
            when {
                ch == '\'' && !inDouble -> inSingle = !inSingle
                ch == '"' && !inSingle -> inDouble = !inDouble
                ch == '#' && !inSingle && !inDouble && i > 0 && (input[i - 1] == ' ' || input[i - 1] == '\t') -> {
                    return input.substring(0, i).trimEnd()
                }
            }
        }
        return input
    }

    private fun classifyEntry(keyName: String, value: String): String? {
        when (keyName) {
            "GEMINI_API_KEY", "GOOGLE_API_KEY", "GOOGLE_AI_KEY", "GEMINI" -> return VaultStore.SLOT_GEMINI
            "OPENROUTER_API_KEY", "OPENROUTER_KEY", "OPENROUTER" -> return VaultStore.SLOT_OPENROUTER
            "GROQ_API_KEY", "GROQ_KEY", "GROQ" -> return VaultStore.SLOT_GROQ
            "MISTRAL_API_KEY", "MISTRAL_KEY", "MISTRAL" -> return VaultStore.SLOT_MISTRAL
            "CHUTES_API_KEY", "CHUTES_KEY", "CHUTES" -> return VaultStore.SLOT_CHUTES
            "COHERE_API_KEY", "COHERE_KEY", "COHERE" -> return VaultStore.SLOT_COHERE
            "CLOUDFLARE_API_TOKEN", "CF_API_TOKEN", "CLOUDFLARE_KEY", "CLOUDFLARE_TOKEN" -> return VaultStore.SLOT_CF_TOKEN
            "CLOUDFLARE_ACCOUNT_ID", "CF_ACCOUNT_ID", "CLOUDFLARE_ACCOUNT" -> return VaultStore.SLOT_CF_ACCOUNT
            "TERMUX_BRIDGE_TOKEN", "TERMUX_HMAC_SECRET", "TERMUX_SECRET", "VOLE_SECRET" -> return VaultStore.SLOT_TERMUX
            "TERMUX_PORT", "VOLE_PORT" -> {
                val port = value.toIntOrNull()
                if (port != null && port in 1024..65535) return VaultStore.SLOT_TERMUX_PORT
            }
        }

        if (value.startsWith("AIza") || value.startsWith("AQ.A")) return VaultStore.SLOT_GEMINI
        if (value.startsWith("sk-or-v1-") || value.startsWith("sk-or-")) return VaultStore.SLOT_OPENROUTER
        if (value.startsWith("gsk_")) return VaultStore.SLOT_GROQ
        if (value.startsWith("mstrl_")) return VaultStore.SLOT_MISTRAL
        if (value.startsWith("cpk_")) return VaultStore.SLOT_CHUTES
        if (HEX_64.matches(value)) return VaultStore.SLOT_TERMUX
        if (HEX_32.matches(value)) return VaultStore.SLOT_CF_ACCOUNT

        if (keyName.contains("COHERE") && value.length >= 20) return VaultStore.SLOT_COHERE
        if ((keyName.contains("CLOUDFLARE") || keyName.startsWith("CF_")) && value.length >= 20) {
            return if (keyName.contains("ACCOUNT")) VaultStore.SLOT_CF_ACCOUNT else VaultStore.SLOT_CF_TOKEN
        }
        if (keyName.contains("TERMUX") && value.length >= 16) return VaultStore.SLOT_TERMUX
        return null
    }
}
