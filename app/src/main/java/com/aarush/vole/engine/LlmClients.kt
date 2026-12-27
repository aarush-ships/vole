package com.aarush.vole.engine

import com.aarush.vole.data.db.ProviderKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import kotlin.math.ceil

data class LlmCallResult(
    val ok: Boolean,
    val rawText: String = "",
    val httpCode: Int = 200,
    val retryAfterSec: Long? = null,
    val error: String? = null
)

class LlmClients(
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mediaJson = "application/json; charset=utf-8".toMediaType()

    suspend fun callHeavy(
        provider: ProviderKind,
        modelId: String,
        apiKey: String,
        systemInstruction: String,
        userPayload: String,
        accountId: String = "",
        imageBase64: String? = null,
        imageMimeType: String? = null,
        useNativeTools: Boolean = false
    ): LlmCallResult = withContext(Dispatchers.IO) {
        val resolvedModel = normalizeModelId(provider, modelId)
        val cleanKey = sanitizeHeaderSecret(apiKey)
        if (apiKey.isNotBlank() && cleanKey == null) {
            return@withContext LlmCallResult(false, httpCode = 401, error = "Invalid characters in ${QuotaGovernor.labelFor(provider)} API key")
        }
        val safeKey = cleanKey.orEmpty()
        when (provider) {
            ProviderKind.GEMINI_FREE -> callGemini(
                resolvedModel, safeKey, systemInstruction, userPayload, imageBase64, imageMimeType, useNativeTools
            )
            ProviderKind.OPENROUTER_FREE -> callOpenAiCompatible(
                endpoint = "https://openrouter.ai/api/v1/chat/completions",
                providerLabel = "OpenRouter",
                modelId = resolvedModel,
                apiKey = safeKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload,
                extraHeaders = mapOf(
                    "HTTP-Referer" to "https://github.com/aarush-ships/vole",
                    "X-Title" to "Vole Android Agent"
                ),
                imageBase64 = imageBase64,
                imageMimeType = imageMimeType,
                useNativeTools = useNativeTools
            )
            ProviderKind.GROQ_FREE -> callOpenAiCompatible(
                endpoint = "https://api.groq.com/openai/v1/chat/completions",
                providerLabel = "Groq",
                modelId = resolvedModel,
                apiKey = safeKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload,
                imageBase64 = imageBase64,
                imageMimeType = imageMimeType,
                useNativeTools = useNativeTools
            )
            ProviderKind.MISTRAL_FREE -> callOpenAiCompatible(
                endpoint = "https://api.mistral.ai/v1/chat/completions",
                providerLabel = "Mistral",
                modelId = resolvedModel,
                apiKey = safeKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload,
                imageBase64 = imageBase64,
                imageMimeType = imageMimeType,
                useNativeTools = useNativeTools
            )
            ProviderKind.CHUTES_FREE -> callOpenAiCompatible(
                endpoint = "https://llm.chutes.ai/v1/chat/completions",
                providerLabel = "Chutes",
                modelId = resolvedModel,
                apiKey = safeKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload,
                imageBase64 = imageBase64,
                imageMimeType = imageMimeType,
                useNativeTools = useNativeTools
            )
            ProviderKind.COHERE_FREE -> callOpenAiCompatible(
                endpoint = "https://api.cohere.com/compatibility/v1/chat/completions",
                providerLabel = "Cohere",
                modelId = resolvedModel,
                apiKey = safeKey,
                systemInstruction = systemInstruction,
                userPayload = userPayload,
                imageBase64 = imageBase64,
                imageMimeType = imageMimeType,
                useNativeTools = useNativeTools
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
                        apiKey = safeKey,
                        systemInstruction = systemInstruction,
                        userPayload = userPayload,
                        imageBase64 = imageBase64,
                        imageMimeType = imageMimeType,
                        useNativeTools = useNativeTools
                    )
                }
            }
            ProviderKind.TERMUX_CLI -> LlmCallResult(false, error = "Termux CLI runs through TermuxBridgeClient.")
        }
    }

    private fun buildPlanParametersSchema(): JsonObject = buildJsonObject {
        put("type", JsonPrimitive("object"))
        put("properties", buildJsonObject {
            put("reply", buildJsonObject { put("type", JsonPrimitive("string")) })
            put("steps", buildJsonObject {
                put("type", JsonPrimitive("array"))
                put("items", buildJsonObject {
                    put("type", JsonPrimitive("object"))
                    put("properties", buildJsonObject {
                        put("layer", buildJsonObject { put("type", JsonPrimitive("string")) })
                        put("tool", buildJsonObject { put("type", JsonPrimitive("string")) })
                        put("args", buildJsonObject { put("type", JsonPrimitive("object")) })
                        put("onError", buildJsonObject { put("type", JsonPrimitive("string")) })
                    })
                    put("required", buildJsonArray {
                        add(JsonPrimitive("layer"))
                        add(JsonPrimitive("tool"))
                    })
                })
            })
            put("needsFollowUp", buildJsonObject { put("type", JsonPrimitive("boolean")) })
        })
        put("required", buildJsonArray {
            add(JsonPrimitive("reply"))
            add(JsonPrimitive("steps"))
        })
    }

    private fun callGemini(
        modelId: String,
        apiKey: String,
        systemInstruction: String,
        userPayload: String,
        imageBase64: String? = null,
        imageMimeType: String? = null,
        useNativeTools: Boolean = false
    ): LlmCallResult {
        if (apiKey.isBlank()) return LlmCallResult(false, httpCode = 401, error = "Missing Gemini API key")
        val safeModel = modelId.replace(Regex("[^A-Za-z0-9._-]"), "")
        if (safeModel.isBlank()) return LlmCallResult(false, httpCode = 400, error = "Invalid Gemini model ID")
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$safeModel:generateContent"

        fun executeOnce(withTools: Boolean): LlmCallResult {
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
                            if (!imageBase64.isNullOrBlank() && !imageMimeType.isNullOrBlank()) {
                                add(buildJsonObject {
                                    put("inlineData", buildJsonObject {
                                        put("mimeType", JsonPrimitive(imageMimeType))
                                        put("data", JsonPrimitive(imageBase64))
                                    })
                                })
                            }
                        })
                    })
                })
                if (withTools) {
                    put("tools", buildJsonArray {
                        add(buildJsonObject {
                            put("functionDeclarations", buildJsonArray {
                                add(buildJsonObject {
                                    put("name", JsonPrimitive("emit_plan"))
                                    put("description", JsonPrimitive("Emit a Vole execution plan with at most one mutating UI step."))
                                    put("parameters", buildPlanParametersSchema())
                                })
                            })
                        })
                    })
                }
                put("generationConfig", buildJsonObject {
                    put("temperature", JsonPrimitive(0.2))
                    if (!withTools) put("responseMimeType", JsonPrimitive("application/json"))
                    put("maxOutputTokens", JsonPrimitive(2048))
                })
            }

            val req = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .post(bodyObj.toString().toRequestBody(mediaJson))
                .build()

            return executeAndExtract(req) { root ->
                val candidate = (root["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
                val content = candidate?.get("content") as? JsonObject
                val parts = content?.get("parts") as? JsonArray
                val fnCall = parts?.firstNotNullOfOrNull { part ->
                    (part as? JsonObject)?.get("functionCall") as? JsonObject
                }
                if (fnCall != null) {
                    val argsObj = fnCall["args"] as? JsonObject
                    if (argsObj != null) return@executeAndExtract argsObj.toString()
                }
                parts?.mapNotNull { part ->
                    val obj = part as? JsonObject ?: return@mapNotNull null
                    val isThought = (obj["thought"] as? JsonPrimitive)?.booleanOrNull == true
                    if (isThought) null
                    else (obj["text"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
                }?.joinToString("").orEmpty()
            }
        }

        val first = executeOnce(withTools = useNativeTools)
        if (!first.ok && useNativeTools && (first.httpCode == 400 || first.httpCode == 404)) {
            return executeOnce(withTools = false)
        }
        return first
    }

    private fun callOpenAiCompatible(
        endpoint: String,
        providerLabel: String,
        modelId: String,
        apiKey: String,
        systemInstruction: String,
        userPayload: String,
        extraHeaders: Map<String, String> = emptyMap(),
        imageBase64: String? = null,
        imageMimeType: String? = null,
        useNativeTools: Boolean = false
    ): LlmCallResult {
        if (apiKey.isBlank()) return LlmCallResult(false, httpCode = 401, error = "Missing $providerLabel API key")

        fun executeOnce(withResponseFormat: Boolean, withTools: Boolean): LlmCallResult {
            val bodyObj = buildJsonObject {
                put("model", JsonPrimitive(modelId))
                put("temperature", JsonPrimitive(0.2))
                put("max_tokens", JsonPrimitive(2048))
                if (withResponseFormat && !withTools) {
                    put("response_format", buildJsonObject {
                        put("type", JsonPrimitive("json_object"))
                    })
                }
                if (withTools) {
                    put("tools", buildJsonArray {
                        add(buildJsonObject {
                            put("type", JsonPrimitive("function"))
                            put("function", buildJsonObject {
                                put("name", JsonPrimitive("emit_plan"))
                                put("description", JsonPrimitive("Emit a Vole execution plan with at most one mutating UI step."))
                                put("parameters", buildPlanParametersSchema())
                            })
                        })
                    })
                }
                put("messages", buildJsonArray {
                    add(buildJsonObject {
                        put("role", JsonPrimitive("system"))
                        put("content", JsonPrimitive(systemInstruction))
                    })
                    add(buildJsonObject {
                        put("role", JsonPrimitive("user"))
                        if (!imageBase64.isNullOrBlank() && !imageMimeType.isNullOrBlank()) {
                            put("content", buildJsonArray {
                                add(buildJsonObject {
                                    put("type", JsonPrimitive("text"))
                                    put("text", JsonPrimitive(userPayload))
                                })
                                add(buildJsonObject {
                                    put("type", JsonPrimitive("image_url"))
                                    put("image_url", buildJsonObject {
                                        put("url", JsonPrimitive("data:$imageMimeType;base64,$imageBase64"))
                                    })
                                })
                            })
                        } else {
                            put("content", JsonPrimitive(userPayload))
                        }
                    })
                })
            }

            val builder = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .post(bodyObj.toString().toRequestBody(mediaJson))
            extraHeaders.forEach { (k, v) -> builder.header(k, v) }

            return executeAndExtract(builder.build()) { root ->
                val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
                val msg = choice?.get("message") as? JsonObject
                val toolCalls = msg?.get("tool_calls") as? JsonArray
                if (toolCalls != null && toolCalls.isNotEmpty()) {
                    return@executeAndExtract normalizeOpenAiToolCallsToPlanJson(toolCalls)
                }
                when (val content = msg?.get("content")) {
                    is JsonNull, null -> ""
                    is JsonPrimitive -> content.contentOrNull.orEmpty()
                    is JsonArray -> content.mapNotNull { part ->
                        val obj = part as? JsonObject ?: return@mapNotNull null
                        if ((obj["type"] as? JsonPrimitive)?.contentOrNull == "thinking") null
                        else (obj["text"] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
                    }.joinToString("")
                    else -> ""
                }
            }
        }

        val first = executeOnce(withResponseFormat = !useNativeTools, withTools = useNativeTools)
        if (!first.ok && useNativeTools && (first.httpCode == 400 || first.httpCode == 404)) {
            val second = executeOnce(withResponseFormat = true, withTools = false)
            if (!second.ok && second.httpCode == 400) {
                return executeOnce(withResponseFormat = false, withTools = false)
            }
            return second
        }
        if (!first.ok && !useNativeTools && first.httpCode == 400) {
            return executeOnce(withResponseFormat = false, withTools = false)
        }
        return first
    }

    private fun normalizeOpenAiToolCallsToPlanJson(toolCalls: JsonArray): String {
        val stepsArray = buildJsonArray {
            for (elem in toolCalls) {
                val fn = (elem as? JsonObject)?.get("function") as? JsonObject ?: continue
                val name = (fn["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val argsRaw = (fn["arguments"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                if (name == "emit_plan" && argsRaw.isNotBlank()) {
                    return argsRaw
                }
                val layer = name.substringBefore('_', "accessibility")
                val tool = name.substringAfter('_', name)
                val argsObj = runCatching { json.parseToJsonElement(argsRaw) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
                add(buildJsonObject {
                    put("layer", JsonPrimitive(layer))
                    put("tool", JsonPrimitive(tool))
                    put("args", argsObj)
                })
            }
        }
        return buildJsonObject {
            put("reply", JsonPrimitive("Executing planned tool step."))
            put("steps", stepsArray)
            put("needsFollowUp", JsonPrimitive(true))
        }.toString()
    }

    private fun executeAndExtract(req: Request, extractor: (JsonObject) -> String): LlmCallResult {
        return runCatching {
            http.newCall(req).execute().use { resp ->
                val raw = resp.peekBody(2L * 1024 * 1024).string()
                val retry = parseRetryAfterSeconds(resp.header("Retry-After"))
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

    private fun sanitizeHeaderSecret(raw: String): String? = companionSanitize(raw)

    private fun companionSanitize(raw: String): String? = LlmClients.sanitizeHeaderSecret(raw)

    private fun parseRetryAfterSeconds(header: String?): Long? {
        val clean = header?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        clean.removeSuffix("s").toDoubleOrNull()?.let { sec ->
            if (sec > 0.0) return ceil(sec).toLong()
        }
        return runCatching {
            val target = ZonedDateTime.parse(clean, DateTimeFormatter.RFC_1123_DATE_TIME)
            Duration.between(ZonedDateTime.now(), target).seconds.coerceAtLeast(1L)
        }.getOrNull()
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

        fun sanitizeHeaderSecret(raw: String): String? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val valid = trimmed.all { ch -> ch in '\u0021'..'\u007e' || ch == ' ' }
            return if (valid) trimmed else null
        }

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
