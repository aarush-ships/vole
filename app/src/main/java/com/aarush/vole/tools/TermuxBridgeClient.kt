package com.aarush.vole.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Layer 2 phone control: HMAC-SHA256 + timestamp + nonce client strictly bound to 127.0.0.1.
 */
class TermuxBridgeClient(
    private val portProvider: () -> Int,
    private val secretProvider: () -> String
) {
    private val rng = SecureRandom()
    private val mediaJson = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()

    suspend fun health(): ToolExecResult = signedRequest("GET", "/v1/health", null)

    suspend fun exec(command: String, approved: Boolean): ToolExecResult {
        val payload = buildJsonObject {
            put("command", JsonPrimitive(command))
            put("approved", JsonPrimitive(approved))
        }
        return signedRequest("POST", "/v1/exec", payload)
    }

    suspend fun batch(commands: List<String>, approved: Boolean): ToolExecResult {
        val payload = buildJsonObject {
            put("approved", JsonPrimitive(approved))
            put("steps", buildJsonArray {
                commands.forEach { cmd ->
                    add(buildJsonObject {
                        put("command", JsonPrimitive(cmd))
                        put("on_error", JsonPrimitive("stop"))
                    })
                }
            })
        }
        return signedRequest("POST", "/v1/batch", payload)
    }

    suspend fun listFiles(path: String): ToolExecResult =
        signedRequest("POST", "/v1/files/list", buildJsonObject { put("path", JsonPrimitive(path.ifBlank { "." })) })

    suspend fun killAll(): ToolExecResult = signedRequest("POST", "/v1/kill", buildJsonObject {})

    /** The bridge stays halted after /v1/kill until it's told to resume. */
    suspend fun resetKill(): ToolExecResult = signedRequest("POST", "/v1/reset", buildJsonObject {})

    private suspend fun signedRequest(method: String, path: String, bodyObj: JsonObject?): ToolExecResult =
        withContext(Dispatchers.IO) {
            val secret = secretProvider()
            if (secret.isBlank()) return@withContext ToolExecResult(false, "Termux bridge token not configured.")

            val bodyBytes = bodyObj?.toString()?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val ts = (System.currentTimeMillis() / 1000L).toString()
            val nonce = randomHex(16)
            val sig = sign(secret, method, path, ts, nonce, bodyBytes)
            val url = "http://127.0.0.1:${portProvider()}$path"

            val builder = Request.Builder()
                .url(url)
                .header("X-Vole-Timestamp", ts)
                .header("X-Vole-Nonce", nonce)
                .header("X-Vole-Signature", sig)

            if (method == "POST") builder.post(bodyBytes.toRequestBody(mediaJson)) else builder.get()

            runCatching {
                http.newCall(builder.build()).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    // The bridge answers 200 with {"ok": false} when a command fails or is
                    // refused, so read that flag too, or failures look like successes.
                    val bodyOk = runCatching {
                        (Json.parseToJsonElement(text) as? JsonObject)?.get("ok")?.jsonPrimitive?.booleanOrNull
                    }.getOrNull()
                    ToolExecResult(resp.isSuccessful && bodyOk != false, text.take(10_000))
                }
            }.getOrElse { err ->
                ToolExecResult(false, "Termux bridge unreachable on 127.0.0.1:${portProvider()} (${err.message})")
            }
        }

    private fun randomHex(bytes: Int): String {
        val buf = ByteArray(bytes)
        rng.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    private fun sign(secret: String, method: String, path: String, ts: String, nonce: String, body: ByteArray): String {
        val bodySha = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
        val canonical = "${method.uppercase()}\n$path\n$ts\n$nonce\n$bodySha"
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return mac.doFinal(canonical.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
