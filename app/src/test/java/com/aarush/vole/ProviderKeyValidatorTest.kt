package com.aarush.vole

import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.engine.KeyCheckResult
import com.aarush.vole.engine.ProviderKeyValidator
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class ProviderKeyValidatorTest {
    private fun validatorReturning(code: Int, onHeaderCheck: ((okhttp3.Request) -> Unit)? = null): ProviderKeyValidator {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                onHeaderCheck?.invoke(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("status-$code")
                    .body("{}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        return ProviderKeyValidator(client)
    }

    @Test
    fun mapsHttpStatusesAndChecksGeminiAndBearerHeaders() = runTest {
        var geminiHeader: String? = null
        var authHeaderOnGemini: String? = null
        val okGemini = validatorReturning(200) { req ->
            assertTrue(req.url.toString().endsWith("/v1beta/models"))
            geminiHeader = req.header("x-goog-api-key")
            authHeaderOnGemini = req.header("Authorization")
        }.verify(ProviderKind.GEMINI_FREE, "AIzaDemoKey")
        assertTrue(okGemini is KeyCheckResult.Valid)
        assertEquals("AIzaDemoKey", geminiHeader)
        assertNull(authHeaderOnGemini)

        var bearerHeader: String? = null
        val okGroq = validatorReturning(200) { req ->
            assertEquals("https://api.groq.com/openai/v1/models", req.url.toString())
            bearerHeader = req.header("Authorization")
        }.verify(ProviderKind.GROQ_FREE, "gsk_demo")
        assertTrue(okGroq is KeyCheckResult.Valid)
        assertEquals("Bearer gsk_demo", bearerHeader)

        val inv401 = validatorReturning(401).verify(ProviderKind.OPENROUTER_FREE, "sk-or-bad")
        assertTrue(inv401 is KeyCheckResult.InvalidKey && inv401.httpCode == 401)

        val inv403 = validatorReturning(403).verify(ProviderKind.MISTRAL_FREE, "mstrl_bad")
        assertTrue(inv403 is KeyCheckResult.InvalidKey && inv403.httpCode == 403)

        val rl = validatorReturning(429).verify(ProviderKind.CHUTES_FREE, "cpk_limit")
        assertTrue(rl is KeyCheckResult.RateLimited)

        val err500 = validatorReturning(500).verify(ProviderKind.COHERE_FREE, "cohere_err")
        assertTrue(err500 is KeyCheckResult.UnexpectedStatus && err500.httpCode == 500)

        val cf = validatorReturning(200) { req ->
            assertEquals("https://api.cloudflare.com/client/v4/user/tokens/verify", req.url.toString())
        }.verify(ProviderKind.CLOUDFLARE_FREE, "cf_tok")
        assertTrue(cf is KeyCheckResult.Valid)
    }

    @Test
    fun mapsNetworkFailureAndNeverLeaksKeyInMessage() = runTest {
        val secret = "sk-or-v1-supersecret999999"
        val client = OkHttpClient.Builder()
            .addInterceptor { throw IOException("timeout talking to endpoint with $secret") }
            .build()
        val res = ProviderKeyValidator(client).verify(ProviderKind.OPENROUTER_FREE, secret)
        assertTrue(res is KeyCheckResult.NetworkError)
        assertFalse((res as KeyCheckResult.NetworkError).message.contains(secret))
    }
}
