package com.aarush.vole.engine

import com.aarush.vole.data.db.ProviderKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class LlmCallResult(
    val ok: Boolean,
    val rawText: String = "",
    val httpCode: Int = 200,
    val retryAfterSec: Long? = null,
    val error: String? = null
)

class LlmClients {
    private val json = Json { ignoreUnknownKeys = true }
    private val mediaJson = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun callHeavy(
        provider: ProviderKind,
        modelId: String,
        apiKey: String,
        systemInstruction: String,
        userPayload: String
    ): LlmCallResult = withContext(Dispatchers.IO) {
        when (provider) {
            ProviderKind.GEMINI_FREE -> callGemini(modelId, apiKey, systemInstruction, userPayload)
            ProviderKind.OPENROUTER_FREE -> callOpenRouter(modelId, apiKey, systemInstruction, userPayload)
            ProviderKind.TERMUX_CLI -> LlmCallResult(false, error = "Termux CLI runs through TermuxBridgeClient.")
        }
    }

    /**
     * Gemini Free Tier REST call: keeps systemInstruction cleanly separated so Gemini
     * implicit context caching reuses the static tool schema across turns.
     */
    private fun callGemini(
        modelId: String,
        apiKey: String,
        systemInstruction: String,
        userPayload: String
    ): LlmCallResult {
        if (apiKey.isBlank()) return LlmCallResult(false, httpCode = 401, error = "Missing Gemini API key")
        val safeModel = modelId.replace(Regex("[^A-Za-z0-9._-]"), "")
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent"

        val bodyObj = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", JsonPrimitive(systemInstruction)) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", JsonPrimitive("user"))
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", JsonPrimitive(userPayload)) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", JsonPrimitive(0.2))
                put("responseMimeType", JsonPrimitive("application/json"))
                put("maxOutputTokens", JsonPrimitive(2048))
                // 2.5 Flash models "think" by default and that counts against maxOutputTokens,
                // which can leave the JSON reply empty or cut off. Flash allows turning it off.
                if (safeModel.contains("flash")) {
                    put("thinkingConfig", buildJsonObject { put("thinkingBudget", JsonPrimitive(0)) })
                }
            })
        }

        // Send API key in header rather than URL query param so proxies/logs never capture it.
        val req = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .post(bodyObj.toString().toRequestBody(mediaJson))
            .build()

        return executeAndExtract(req) { root ->
            // Join every non-thought text part; the reply isn't always in parts[0].
            root["candidates"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")?.jsonObject
                ?.get("parts")?.jsonArray
                ?.mapNotNull { part ->
                    val obj = part.jsonObject
                    if (obj["thought"]?.jsonPrimitive?.content == "true") null
                    else obj["text"]?.jsonPrimitive?.content
                }
                ?.joinToString("")
                .orEmpty()
        }
    }

    /**
     * OpenRouter Free Tier call: structured JSON mode so 1 request returns the full
     * multi-step tool bundle instead of burning multiple calls from the 50/day cap.
     */
    private fun callOpenRouter(
        modelId: String,
        apiKey: String,
        systemInstruction: String,
        userPayload: String
    ): LlmCallResult {
        if (apiKey.isBlank()) return LlmCallResult(false, httpCode = 401, error = "Missing OpenRouter API key")
        val bodyObj = buildJsonObject {
            put("model", JsonPrimitive(modelId))
            put("temperature", JsonPrimitive(0.2))
            put("max_tokens", JsonPrimitive(2048))
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", JsonPrimitive("system"))
                    put("content", JsonPrimitive(systemInstruction))
                })
                add(buildJsonObject {
                    put("role", JsonPrimitive("user"))
                    put("content", JsonPrimitive(userPayload))
                })
            })
        }

        val req = Request.Builder()
            .url("https://openrouter.ai/api/v1/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("HTTP-Referer", "https://github.com/aarush-ships/vole")
            .header("X-Title", "Vole Android Agent")
            .post(bodyObj.toString().toRequestBody(mediaJson))
            .build()

        return executeAndExtract(req) { root ->
            root["choices"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")?.jsonObject
                ?.get("content")?.jsonPrimitive?.content.orEmpty()
        }
    }

    private fun executeAndExtract(req: Request, extractor: (JsonObject) -> String): LlmCallResult {
        return runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val retry = resp.header("Retry-After")?.toLongOrNull()
                if (!resp.isSuccessful) {
                    return LlmCallResult(false, httpCode = resp.code, retryAfterSec = retry, error = "HTTP ${resp.code}: ${raw.take(240)}")
                }
                val parsed = json.parseToJsonElement(raw) as? JsonObject
                    ?: return LlmCallResult(false, httpCode = resp.code, error = "Unexpected response from model API")
                val text = extractor(parsed)
                if (text.isBlank()) LlmCallResult(false, httpCode = resp.code, error = "Empty model output")
                else LlmCallResult(true, rawText = text, httpCode = resp.code)
            }
        }.getOrElse { err ->
            LlmCallResult(false, httpCode = -1, error = err.message ?: "Network error")
        }
    }
}
