package com.aarush.vole

import com.aarush.vole.data.db.ProviderKind
import com.aarush.vole.engine.HeavyRequestPlanner
import com.aarush.vole.engine.LlmClients
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class LlmClientsToolCallingTest {
    @Test
    fun openAiCompatibleSendsResponseFormatAndRetriesOnceWithoutItOnHttp400() = runTest {
        val capturedBodies = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                capturedBodies += buf.readUtf8()
                val code = if (capturedBodies.size == 1) 400 else 200
                val body = if (code == 400) {
                    """{"error":"response_format unsupported"}"""
                } else {
                    """{"choices":[{"message":{"content":"{\"reply\":\"ok\",\"steps\":[]}"}}]}"""
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code == 400) "Bad Request" else "OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val llm = LlmClients(client)
        val res = llm.callHeavy(ProviderKind.GROQ_FREE, "llama-3.3-70b-versatile", "gsk_test", "sys", "hello")
        assertTrue(res.ok)
        assertEquals(2, capturedBodies.size)
        assertTrue(capturedBodies[0].contains("\"response_format\""))
        assertTrue(capturedBodies[0].contains("json_object"))
        assertFalse(capturedBodies[1].contains("\"response_format\""))
    }

    @Test
    fun openAiCompatibleNormalizesNativeToolCallsIntoSingleSequentialUiAction() = runTest {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val body = """
                    {
                      "choices": [{
                        "message": {
                          "content": null,
                          "tool_calls": [
                            {
                              "id": "call_1",
                              "type": "function",
                              "function": {
                                "name": "accessibility_tap",
                                "arguments": "{\"target\":\"Mom\"}"
                              }
                            },
                            {
                              "id": "call_2",
                              "type": "function",
                              "function": {
                                "name": "accessibility_type",
                                "arguments": "{\"text\":\"Hi\"}"
                              }
                            }
                          ]
                        }
                      }]
                    }
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val llm = LlmClients(client)
        val res = llm.callHeavy(
            provider = ProviderKind.OPENROUTER_FREE,
            modelId = "openrouter/free",
            apiKey = "sk-or-test",
            systemInstruction = "sys",
            userPayload = "hello",
            useNativeTools = true
        )
        assertTrue(res.ok)
        val plan = HeavyRequestPlanner.parsePlan(res.rawText)
        assertEquals(1, plan.steps.size)
        assertEquals("accessibility", plan.steps[0].layer)
        assertEquals("tap", plan.steps[0].tool)
        assertTrue(plan.needsFollowUp)
    }

    @Test
    fun geminiExtractsNativeFunctionCallAndEnforcesSingleUiAction() = runTest {
        val capturedBodies = mutableListOf<String>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val buf = Buffer()
                req.body?.writeTo(buf)
                capturedBodies += buf.readUtf8()
                val body = """
                    {
                      "candidates": [{
                        "content": {
                          "parts": [{
                            "functionCall": {
                              "name": "emit_plan",
                              "args": {
                                "reply": "Opening chat",
                                "steps": [
                                  {"layer":"accessibility","tool":"tap","args":{"target":"Mom"}},
                                  {"layer":"accessibility","tool":"type","args":{"text":"Hi"}}
                                ],
                                "needsFollowUp": false
                              }
                            }
                          }]
                        }
                      }]
                    }
                """.trimIndent()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val llm = LlmClients(client)
        val res = llm.callHeavy(
            provider = ProviderKind.GEMINI_FREE,
            modelId = "gemini-3.5-flash-lite",
            apiKey = "AIzaTest",
            systemInstruction = "sys",
            userPayload = "hello",
            useNativeTools = true
        )
        assertTrue(res.ok)
        assertTrue(capturedBodies[0].contains("functionDeclarations"))
        val plan = HeavyRequestPlanner.parsePlan(res.rawText)
        assertEquals(1, plan.steps.size)
        assertEquals("tap", plan.steps[0].tool)
        assertTrue(plan.needsFollowUp)
    }
}
