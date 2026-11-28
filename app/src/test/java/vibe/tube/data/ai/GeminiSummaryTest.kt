package vibe.tube.data.ai

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test
import java.net.Proxy

class GeminiSummaryTest {
    @Test fun translatesCommentsAsTextWithoutFetchingVideo() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""{"candidates":[{"content":{"parts":[{"text":"Hay quá!"}]}}]}""").build())
            val client = GeminiSummaryClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), Json, server.url("/").toString())
            assertEquals("Hay quá!", client.translateComment("This slaps!", "vi", "test-key"))
            val body = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
            val part = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray.single().jsonObject
            assertEquals("This slaps!", part["text"]!!.jsonPrimitive.content)
            assertFalse(part.containsKey("fileData"))
            assertEquals(1, server.requestCount)
        }
    }
    @Test fun usesPublicVideoInputAndReturnsOnlyVisibleText() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""{"candidates":[{"content":{"parts":[{"thought":true,"text":"hidden"},{"text":"Summary."}]}}]}""").build())
            val client = GeminiSummaryClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), Json,
                server.url("/v1beta/models/test:generateContent").toString())
            assertEquals("Summary.", client.summarize("dQw4w9WgXcQ", "Vietnamese", "test-key"))
            val request = server.takeRequest()
            assertEquals("test-key", request.headers["x-goog-api-key"])
            assertNull(request.url.queryParameter("key"))
            assertNull(request.headers["Cookie"])
            val root = Json.parseToJsonElement(request.body!!.utf8()).jsonObject
            val parts = root["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray
            assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", parts[0].jsonObject["fileData"]!!.jsonObject["fileUri"]!!.jsonPrimitive.content)
            assertEquals(0.5, parts[0].jsonObject["videoMetadata"]!!.jsonObject["fps"]!!.jsonPrimitive.double, 0.001)
            val gen = root["generationConfig"]!!.jsonObject
            assertEquals("MEDIA_RESOLUTION_MEDIUM", gen["mediaResolution"]!!.jsonPrimitive.content)
            assertEquals(GeminiSummaryClient.MAX_OUTPUT_TOKENS, gen["maxOutputTokens"]!!.jsonPrimitive.int)
            assertEquals("medium", gen["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun retriesLongVideoWithLowResolutionWhenTokenLimitExceeded() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().code(400).body("""{"error":{"message":"Input token count exceeds the maximum limit"}}""").build())
            server.enqueue(MockResponse.Builder().body("""{"candidates":[{"content":{"parts":[{"text":"Long summary."}]}}]}""").build())
            val client = GeminiSummaryClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), Json, server.url("/").toString())
            assertEquals("Long summary.", client.summarize("dQw4w9WgXcQ", "Vietnamese", "test-key"))
            val first = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
            val second = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
            assertEquals("MEDIA_RESOLUTION_MEDIUM", first["generationConfig"]!!.jsonObject["mediaResolution"]!!.jsonPrimitive.content)
            assertEquals("MEDIA_RESOLUTION_LOW", second["generationConfig"]!!.jsonObject["mediaResolution"]!!.jsonPrimitive.content)
            assertEquals(0.2, second["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["videoMetadata"]!!.jsonObject["fps"]!!.jsonPrimitive.double, 0.001)
        }
    }

    @Test fun translatesSubtitlesWithPriorAndNextContextWindow() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""{"candidates":[{"content":{"parts":[{"text":"[\"Và thế là anh ấy đi.\",\"Không quay đầu lại.\"]"}]}}]}""").build())
            val client = GeminiSummaryClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), Json, server.url("/").toString())
            val out = client.translateLines(
                lines = listOf("And so he left.", "Never looking back."),
                target = "vi",
                apiKey = "test-key",
                priorContext = listOf("He packed his bag." to "Anh ấy thu dọn hành lý."),
                nextContext = listOf("The rain began to fall."),
            )
            assertEquals(listOf("Và thế là anh ấy đi.", "Không quay đầu lại."), out)
            val root = Json.parseToJsonElement(server.takeRequest().body!!.utf8()).jsonObject
            val gen = root["generationConfig"]!!.jsonObject
            assertEquals(GeminiSummaryClient.MAX_OUTPUT_TOKENS, gen["maxOutputTokens"]!!.jsonPrimitive.int)
            assertEquals("low", gen["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)
            val userText = root["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content
            val payload = Json.parseToJsonElement(userText).jsonObject
            assertEquals(1, payload["prior"]!!.jsonArray.size)
            assertEquals(2, payload["translate"]!!.jsonArray.size)
            assertEquals(1, payload["next"]!!.jsonArray.size)
        }
    }

    @Test fun defaultsToGemini4HydrogenAndFallsBackOnQuota() = runBlocking {
        assertTrue(GeminiSummaryClient.DEFAULT_ENDPOINT.contains("/models/gemini-4-hydrogen:generateContent"))
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().code(429).body("{}").build())
            server.enqueue(MockResponse.Builder().body("""{"candidates":[{"content":{"parts":[{"text":"Fallback ok"}]}}]}""").build())
            val client = GeminiSummaryClient(
                OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
                Json,
                endpoint = server.url("/v1beta/models/gemini-4-hydrogen:generateContent").toString(),
                fallbackEndpoint = server.url("/v1beta/models/gemini-3.5-flash-lite:generateContent").toString(),
            )
            assertEquals("Fallback ok", client.translateComment("Hello", "vi", "test-key"))
            val firstReq = server.takeRequest()
            val secondReq = server.takeRequest()
            assertTrue(firstReq.url.encodedPath.contains("gemini-4-hydrogen"))
            assertTrue(secondReq.url.encodedPath.contains("gemini-3.5-flash-lite"))
            val firstGen = Json.parseToJsonElement(firstReq.body!!.utf8()).jsonObject["generationConfig"]!!.jsonObject
            val secondGen = Json.parseToJsonElement(secondReq.body!!.utf8()).jsonObject["generationConfig"]!!.jsonObject
            assertEquals(GeminiSummaryClient.MAX_OUTPUT_TOKENS, firstGen["maxOutputTokens"]!!.jsonPrimitive.int)
            assertEquals("low", firstGen["thinkingConfig"]!!.jsonObject["thinkingLevel"]!!.jsonPrimitive.content)
            assertFalse(secondGen.containsKey("thinkingConfig"))
            assertEquals(GeminiSummaryClient.FALLBACK_MAX_OUTPUT_TOKENS, secondGen["maxOutputTokens"]!!.jsonPrimitive.int)
        }
    }

    @Test fun retriesPrimaryAndFallsBackAcrossChainOn503Unavailable() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val overload = """{"error":{"code":503,"status":"UNAVAILABLE","message":"This model is currently experiencing high demand."}}"""
            server.enqueue(MockResponse.Builder().code(503).body(overload).build())
            server.enqueue(MockResponse.Builder().code(503).body(overload).build())
            server.enqueue(MockResponse.Builder().code(503).body(overload).build())
            server.enqueue(MockResponse.Builder().body("""{"candidates":[{"content":{"parts":[{"text":"Saved by 3.5"}]}}]}""").build())
            val client = GeminiSummaryClient(
                OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(),
                Json,
                endpoint = server.url("/v1beta/models/gemini-4-hydrogen:generateContent").toString(),
                fallbackEndpoints = listOf(
                    server.url("/v1beta/models/gemini-3.8-flash:generateContent").toString(),
                    server.url("/v1beta/models/gemini-3.5-flash-lite:generateContent").toString(),
                ),
                transientRetryDelayMs = 0L,
            )
            assertEquals("Saved by 3.5", client.summarize("dQw4w9WgXcQ", "Vietnamese", "test-key"))
            val r1 = server.takeRequest()
            val r2 = server.takeRequest()
            val r3 = server.takeRequest()
            val r4 = server.takeRequest()
            assertTrue(r1.url.encodedPath.contains("gemini-4-hydrogen"))
            assertTrue(r2.url.encodedPath.contains("gemini-4-hydrogen"))
            assertTrue(r3.url.encodedPath.contains("gemini-3.8-flash"))
            assertTrue(r4.url.encodedPath.contains("gemini-3.5-flash-lite"))
            val r3Gen = Json.parseToJsonElement(r3.body!!.utf8()).jsonObject["generationConfig"]!!.jsonObject
            val r4Gen = Json.parseToJsonElement(r4.body!!.utf8()).jsonObject["generationConfig"]!!.jsonObject
            assertTrue(r3Gen.containsKey("thinkingConfig"))
            assertFalse(r4Gen.containsKey("thinkingConfig"))
            assertEquals(GeminiSummaryClient.FALLBACK_MAX_OUTPUT_TOKENS, r4Gen["maxOutputTokens"]!!.jsonPrimitive.int)
        }
    }

    @Test fun quotaAndKeyErrorsAreMappedWithoutAutomaticRetries() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            val client = GeminiSummaryClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), Json,
                server.url("/").toString())
            for ((code, expected) in listOf(429 to SummaryFailure.Quota, 403 to SummaryFailure.Key, 400 to SummaryFailure.Video)) {
                server.enqueue(MockResponse.Builder().code(code).body("{}").build())
                try { client.summarize("dQw4w9WgXcQ", "Vietnamese", "test-key"); fail("Expected error") }
                catch (e: SummaryException) { assertEquals(expected, e.failure) }
            }
            assertEquals(3, server.requestCount)
            server.enqueue(MockResponse.Builder().code(400).body("""{"error":{"message":"API key test-key is not valid","details":[{"reason":"API_KEY_INVALID"}]}}""").build())
            try { client.summarize("dQw4w9WgXcQ", "Vietnamese", "test-key"); fail("Expected invalid key") }
            catch (e: SummaryException) {
                assertEquals(SummaryFailure.Key, e.failure)
                assertFalse(e.detail.orEmpty().contains("test-key"))
                assertTrue(e.detail.orEmpty().contains("[KEY]"))
            }
        }
    }

    @Test fun emptyGenerationIsNotTreatedAsASuccess() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body("""{"candidates":[],"promptFeedback":{"blockReason":"SAFETY"}}""").build())
            val client = GeminiSummaryClient(OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build(), Json, server.url("/").toString())
            try { client.summarize("dQw4w9WgXcQ", "Vietnamese", "test-key"); fail("Expected error") }
            catch (e: SummaryException) { assertEquals(SummaryFailure.Empty, e.failure) }
        }
    }
}
