package com.aarush.vole.engine

import com.aarush.vole.data.db.ProviderKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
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
        userPayload: String,
        accountId: String = ""
    ): LlmCallResult = withContext(Dispatchers.IO) {
        val resolvedModel = normalizeModelId(provider, modelId)
        when (provider) {
            ProviderKind.GEMINI_FREE -> callGemini(resolvedModel, apiKey, systemInstruction, userPayload)
            ProviderKind.OPENROUTER_FREE -> callOpenAiCompatible(
                endpoint = "https://openrouter.ai/api/v1/chat/completions",
                providerLabel = "OpenRouter",
                modelId = resolvedModel,
                apiKey = apiKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload,
                extraHeaders = mapOf(
                    "HTTP-Referer" to "https://github.com/aarush-ships/vole",
                    "X-Title" to "Vole Android Agent"
                )
            )
            ProviderKind.GROQ_FREE -> callOpenAiCompatible(
                endpoint = "https://api.groq.com/openai/v1/chat/completions",
                providerLabel = "Groq",
                modelId = resolvedModel,
                apiKey = apiKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload
            )
            ProviderKind.MISTRAL_FREE -> callOpenAiCompatible(
                endpoint = "https://api.mistral.ai/v1/chat/completions",
                providerLabel = "Mistral",
                modelId = resolvedModel,
                apiKey = apiKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload
            )
            ProviderKind.CHUTES_FREE -> callOpenAiCompatible(
                endpoint = "https://llm.chutes.ai/v1/chat/completions",
                providerLabel = "Chutes",
                modelId = resolvedModel,
                apiKey = apiKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload
            )
            ProviderKind.COHERE_FREE -> callOpenAiCompatible(
                endpoint = "https://api.cohere.ai/compatibility/v1/chat/completions",
                providerLabel = "Cohere",
                modelId = resolvedModel,
                apiKey = apiKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload
            )
            ProviderKind.CLOUDFLARE_FREE -> {
                val safeAcct = accountId.replace(Regex("[^A-Za-z0-9_-]"), "")
                if (safeAcct.isBlank()) {
                    LlmCallResult(false, httpCode = 400, error = "Missing Cloudflare Account ID in Vault")
                } else {
                    callOpenAiCompatible(
                        endpoint = "https://api.cloudflare.com/client/v4/accounts/$safeAcct/ai/v1/chat/completions",
                        providerLabel = "Cloudflare",
                        modelId = resolvedModel,
                        apiKey = apiKey,
                        systemInstruction = systemInstruction,
                        userPayload = userPayload
                    )
                }
            }
            ProviderKind.TERMUX_CLI -> LlmCallResult(false, error = "Termux CLI runs through TermuxBridgeClient.")
        }
    }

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
                // Gemini 3.5 Flash-Lite defaults to MINIMAL thinking; deprecated thinkingBudget causes 400.
            })
        }

        val req = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey)
            .post(bodyObj.toString().toRequestBody(mediaJson))
            .build()

        return executeAndExtract(req) { root ->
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

    private fun callOpenAiCompatible(
        endpoint: String,
        providerLabel: String,
        modelId: String,
        apiKey: String,
        systemInstruction: String,
        userPayload: String,
        extraHeaders: Map<String, String> = emptyMap()
    ): LlmCallResult {
        if (apiKey.isBlank()) return LlmCallResult(false, httpCode = 401, error = "Missing $providerLabel API key")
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

        val builder = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .post(bodyObj.toString().toRequestBody(mediaJson))
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }

        return executeAndExtract(builder.build()) { root ->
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

    companion object {
        private val RETIRED_GEMINI_MODELS = setOf(
            "gemini-2.5-flash-lite",
            "gemini-2.5-flash",
            "gemini-2.5-flash-preview-09-2025",
            "gemini-2.0-flash",
            "gemini-2.0-flash-lite",
            "gemini-1.5-flash",
            "gemini-1.5-pro"
        )
        private val RETIRED_OPENROUTER_MODELS = setOf(
            "deepseek/deepseek-r1:free",
            "meta-llama/llama-3.3-70b-instruct:free",
            "qwen/qwen-2.5-coder-32b-instruct:free",
            "qwen/qwen3-coder:free",
            "openai/gpt-oss-120b:free",
            "poolside/laguna-s-2.1:free"
        )
        private val RETIRED_CHUTES_MODELS = setOf(
            "deepseek-ai/DeepSeek-R1"
        )

        fun normalizeModelId(provider: ProviderKind, rawModel: String): String {
            val trimmed = rawModel.trim().removePrefix("models/")
            if (trimmed.isBlank()) return QuotaGovernor.defaultModelFor(provider)
            return when (provider) {
                ProviderKind.GEMINI_FREE ->
                    if (trimmed in RETIRED_GEMINI_MODELS) "gemini-3.5-flash-lite" else trimmed
                ProviderKind.OPENROUTER_FREE ->
                    if (trimmed in RETIRED_OPENROUTER_MODELS) "openrouter/free" else trimmed
                ProviderKind.CHUTES_FREE ->
                    if (trimmed in RETIRED_CHUTES_MODELS) "Qwen/Qwen3.8-27B-TEE" else trimmed
                else -> trimmed
            }
        }
    }
}
