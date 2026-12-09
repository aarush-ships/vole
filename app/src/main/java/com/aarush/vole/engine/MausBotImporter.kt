package com.aarush.vole.engine

import com.aarush.vole.data.db.BotEntity
import com.aarush.vole.data.db.PermissionMode
import com.aarush.vole.data.db.ProviderKind
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
data class ImportedBotPayload(
    val name: String = "Imported Bot",
    val handle: String = "",
    val role: String = "Custom Agent",
    val systemPrompt: String = "",
    val instructions: String = "",
    val model: String = "gemini-3.5-flash-lite"
)

/**
 * Safely parses a MausBot / Grok Bot export JSON blob into a least-privilege Vole BotEntity.
 * All imported bots start with ASK_ALWAYS and all 3 phone-control layers disabled until the user opts in.
 */
object MausBotImporter {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private const val MAX_IMPORT_BYTES = 32_768
    private const val MAX_PROMPT_CHARS = 4_000
    private val FENCE_START = Regex("^```[a-zA-Z0-9_-]*\\s*")
    private val FENCE_END = Regex("\\s*```$")
    private val UNTRUSTED_END_TAG = Regex("</?UNTRUSTED_SCREEN_OR_TOOL_OUTPUT>", RegexOption.IGNORE_CASE)
    private val USER_REQ_TAG = Regex("\\[CURRENT USER REQUEST[^\\]]*\\]", RegexOption.IGNORE_CASE)

    fun parseToBot(rawJson: String): Result<BotEntity> = runCatching {
        require(rawJson.length <= MAX_IMPORT_BYTES) { "Import payload exceeds 32 KB safety cap." }
        val cleaned = rawJson.trim()
            .replace(FENCE_START, "")
            .replace(FENCE_END, "")
            .trim()
        val parsed = json.decodeFromString<ImportedBotPayload>(cleaned)

        val safeName = parsed.name.replace(Regex("[\r\n\t]"), " ").trim().take(48).ifBlank { "Imported Bot" }
        val safeHandle = parsed.handle.ifBlank { safeName }
            .lowercase()
            .replace(Regex("[^a-z0-9_]"), "")
            .take(20)
            .ifBlank { "bot" }
        val safeModel = parsed.model.replace(Regex("[^A-Za-z0-9._:/-]"), "").take(80).ifBlank { "gemini-3.5-flash-lite" }
        val safePrompt = parsed.systemPrompt.ifBlank { parsed.instructions }
            .replace(UNTRUSTED_END_TAG, "[REDACTED]")
            .replace(USER_REQ_TAG, "[REDACTED]")
            .trim()
            .take(MAX_PROMPT_CHARS)
            .ifBlank { "Helpful pocket agent." }

        val provider = if (safeModel.contains("/") || safeModel.endsWith(":free")) {
            ProviderKind.OPENROUTER_FREE
        } else {
            ProviderKind.GEMINI_FREE
        }

        BotEntity(
            id = "bot_${UUID.randomUUID().toString().take(8)}",
            name = safeName,
            handle = safeHandle,
            roleTag = parsed.role.replace(Regex("[\r\n]"), " ").trim().take(48).ifBlank { "Imported Agent" },
            systemPrompt = safePrompt,
            provider = provider,
            modelId = LlmClients.normalizeModelId(provider, safeModel),
            permissionMode = PermissionMode.ASK_ALWAYS,
            allowIntents = false,
            allowTermux = false,
            allowAccessibility = false
        )
    }
}
