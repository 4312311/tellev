package app.tellev.core.provider

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Protocol
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files as NioFiles

class ProviderCallLogTest {

    private fun cannedResponse(code: Int, body: String, type: MediaType? = null): (okhttp3.Interceptor.Chain) -> Response = { chain ->
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code == 404) "Not Found" else "OK")
            .body(body.toResponseBody(type))
            .build()
    }

    private fun clientWith(canned: (okhttp3.Interceptor.Chain) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            // 日志拦截器必须在 canned 之前：应用拦截器不调 chain.proceed 就返回时，
            // 链会停在它那里，排在后面的日志拦截器永远不会执行。
            .addInterceptor(ProviderCallLog.interceptor)
            .addInterceptor(canned)
            .build()

    @Test
    fun `readableBody strips html down to plain text and keeps json as is`() {
        assertEquals(
            "Page not found",
            ProviderCallLog.readableBody("<html><head><title>404</title></head><body><h1>Page not found</h1></body></html>"),
        )
        assertEquals("""{"error":{"message":"bad key"}}""", ProviderCallLog.readableBody("""{"error":{"message":"bad key"}}"""))
        assertEquals("", ProviderCallLog.readableBody("   "))
    }

    @Test
    fun `formatFailure carries status code method path and readable body`() {
        val message = ProviderCallLog.formatFailure(
            code = 404,
            method = "POST",
            url = "https://relay.example.com/v1/chat/completions",
            body = "<html>Page not found</html>",
            fallback = "Not Found",
        )
        assertTrue(message, message.startsWith("HTTP 404 (POST /v1/chat/completions):"))
        assertTrue(message, message.contains("Page not found"))
        // 没有 body 时回退到 fallback 短语
        assertEquals(
            "HTTP 502 (GET /v1/models): Bad Gateway",
            ProviderCallLog.formatFailure(502, "GET", "https://x.test/v1/models", body = "", fallback = "Bad Gateway"),
        )
    }

    @Test
    fun `formatLine shows duration in seconds`() {
        val entry = ProviderCallLog.Entry(
            timeMs = 0L,
            method = "POST",
            url = "https://api.test/v1/chat/completions",
            code = 200,
            durationMs = 12345L,
            bodySample = "",
        )
        val line = ProviderCallLog.formatLine(entry)
        assertTrue("duration should be in seconds: $line", line.contains("(12.3s)"))
        assertTrue("no raw ms suffix allowed: $line", !line.contains("ms)"))
        // 错误记录（code=null）同样以秒显示
        val err = entry.copy(code = null, bodySample = "Timeout")
        assertTrue(
            "error line should show seconds: ${ProviderCallLog.formatLine(err)}",
            ProviderCallLog.formatLine(err).startsWith("[API] ERR POST https://api.test/v1/chat/completions (12.3s)"),
        )
        // 类型标签跟随记录类型且可在查看页正文中隐藏
        val comfy = entry.copy(kind = ProviderCallLog.Kind.COMFYUI)
        assertTrue(ProviderCallLog.formatLine(comfy).startsWith("[ComfyUI] HTTP 200 POST"))
        assertFalse(ProviderCallLog.formatLine(comfy, includeKind = false).startsWith("[ComfyUI]"))
        val tts = entry.copy(kind = ProviderCallLog.Kind.TTS)
        assertTrue(ProviderCallLog.formatLine(tts).startsWith("[TTS] HTTP 200 POST"))
    }

    @Test
    fun `interceptor records failed calls with redacted query and body sample`() = runBlocking {
        ProviderCallLog.clear()
        val client = clientWith(cannedResponse(404, "<html><h1>Page not found</h1></html>"))
        client.newCall(
            Request.Builder()
                .url("https://relay.example.com/v1/chat/completions?key=SECRET")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { assertEquals(404, it.code) }

        val entry = ProviderCallLog.lastFailure()
        assertTrue("expected a recorded failure", entry != null)
        entry!!
        assertEquals(404, entry.code)
        assertEquals("POST", entry.method)
        assertTrue("query key must be redacted: ${entry.url}", entry.url.contains("key=***"))
        assertTrue("html body should be readable: ${entry.bodySample}", entry.bodySample.contains("Page not found"))
        assertTrue(entry.durationMs >= 0)
    }

    @Test
    fun `interceptor records successful calls without body and clear empties the buffer`() = runBlocking {
        ProviderCallLog.clear()
        val client = clientWith(cannedResponse(200, "{}"))
        client.newCall(Request.Builder().url("https://api.test/v1/models").get().build())
            .execute().use { assertEquals(200, it.code) }

        val entry = ProviderCallLog.lastFailure()
        assertNull("2xx must not count as failure", entry)
        assertTrue(ProviderCallLog.recent().isNotEmpty())
        assertTrue(ProviderCallLog.recent().last().bodySample.isEmpty())

        ProviderCallLog.clear()
        assertTrue(ProviderCallLog.recent().isEmpty())
    }

    @Test
    fun `detail capture keeps pretty request json and tees the streamed response when enabled`() = runBlocking {
        ProviderCallLog.install(null)
        ProviderCallLog.clear()
        ProviderCallLog.setDetailEnabled(true)
        try {
            val sse = listOf(
                """data: {"choices":[{"delta":{"role":"assistant","content":""}}]}""",
                """data: {"choices":[{"delta":{"content":"你好"}}]}""",
                """data: {"choices":[{"delta":{"content":"，世界"}}]}""",
                "data: [DONE]",
                "",
            ).joinToString("\n\n")
            val client = clientWith(cannedResponse(200, sse, "text/event-stream".toMediaType()))
            client.newCall(
                Request.Builder()
                    .url("https://api.test/v1/chat/completions")
                    .post("""{"model":"m","messages":[{"role":"user","content":"hi"}]}""".toRequestBody("application/json".toMediaType()))
                    .build(),
            ).execute().use { response ->
                // 像流式适配器那样逐行读完再关闭；tee 必须在关闭时把全文落下。
                val source = response.body!!.source()
                while (source.readUtf8Line() != null) { /* drain */ }
            }

            val detail = ProviderCallLog.recent().last().detail!!
            assertTrue("tee must finish with the body", detail.complete)
            assertTrue("request should be pretty-printed: ${detail.request}", detail.request!!.contains("\n    \"model\": \"m\""))
            assertEquals(sse, detail.response)
            assertEquals("你好，世界", detail.responseText)
        } finally {
            ProviderCallLog.setDetailEnabled(false)
            ProviderCallLog.install(null)
        }
    }

    @Test
    fun `detail stays off unless the switch is on`() = runBlocking {
        ProviderCallLog.install(null)
        ProviderCallLog.clear()
        val client = clientWith(cannedResponse(200, "{}"))
        client.newCall(
            Request.Builder()
                .url("https://api.test/v1/models")
                .post("""{"a":1}""".toRequestBody("application/json".toMediaType()))
                .build(),
        ).execute().use { it.body!!.string() }
        assertNull("no detail must be kept while disabled", ProviderCallLog.recent().last().detail)
    }

    @Test
    fun `extractText joins sse deltas and unwraps json responses`() {
        // Anthropic: text_delta carries the reply under `text`; thinking_delta is a
        // reasoning field and must not leak into the merged reply text.
        val anthropic = listOf(
            """data: {"type":"content_block_delta","delta":{"type":"thinking_delta","thinking":"let me"}}""",
            """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Hi"}}""",
        ).joinToString("\n\n")
        assertEquals("Hi", ProviderCallLog.extractText(anthropic))
        // OpenAI-compatible stream with a separate chain-of-thought field
        val glm = listOf(
            """data: {"choices":[{"delta":{"content":null,"reasoning_content":"有一梦"}}]}""",
            """data: {"choices":[{"delta":{"content":"你好"}}]}""",
        ).joinToString("\n\n")
        assertEquals("你好", ProviderCallLog.extractText(glm))
        // Gemini streaming without alt=sse: a JSON array of chunks
        assertEquals(
            "Hello",
            ProviderCallLog.extractText("""[{"candidates":[{"content":{"parts":[{"text":"Hel"}]}}]},{"candidates":[{"content":{"parts":[{"text":"lo"}]}}]}]"""),
        )
        // OpenAI non-stream
        assertEquals("ok", ProviderCallLog.extractText("""{"choices":[{"message":{"role":"assistant","content":"ok"}}]}"""))
        // Plain-text completion is returned as is
        assertEquals("raw text", ProviderCallLog.extractText("raw text"))
        assertEquals("", ProviderCallLog.extractText("   "))
    }

    private fun typedClient(
        kind: ProviderCallLog.Kind,
        canned: (okhttp3.Interceptor.Chain) -> Response,
    ): OkHttpClient = OkHttpClient.Builder()
        .addInterceptor(ProviderCallLog.interceptorFor(kind))
        .addInterceptor(canned)
        .build()

    private fun tempStore(): File {
        val dir = NioFiles.createTempDirectory("provider-log-test").toFile()
        return File(dir, "run-log.json")
    }

    @Test
    fun `binary responses are summarized instead of captured as text`() = runBlocking {
        ProviderCallLog.install(null, null, null)
        ProviderCallLog.clear()
        ProviderCallLog.setDetailEnabled(true)
        try {
            val payload = ByteArray(1024) { 0x7f.toByte() }
            val client = typedClient(ProviderCallLog.Kind.TTS) { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("audio/wav".toMediaType()))
                    .build()
            }
            client.newCall(
                Request.Builder()
                    .url("http://127.0.0.1:8092/v1/audio/speech")
                    .post("""{"input":"你好","voice":"default"}""".toRequestBody("application/json".toMediaType()))
                    .build(),
            ).execute().use { response -> assertEquals(1024, response.body!!.bytes().size) }

            val entry = ProviderCallLog.recent().last()
            assertEquals(ProviderCallLog.Kind.TTS, entry.kind)
            val detail = entry.detail!!
            assertTrue(detail.complete)
            assertTrue(detail.binary)
            assertTrue("binary summary expected: ${detail.response}", detail.response!!.contains("binary audio/wav"))
            assertTrue(detail.response!!.contains("1024 bytes"))
            assertEquals("", detail.responseText)
            assertTrue("request JSON must still be captured", detail.request!!.contains("\"input\""))
        } finally {
            ProviderCallLog.setDetailEnabled(false)
            ProviderCallLog.install(null, null, null)
        }
    }

    @Test
    fun `comfyui history polling is coalesced until the job finishes`() = runBlocking {
        ProviderCallLog.install(null, null, null)
        ProviderCallLog.clear()
        try {
            var historyCalls = 0
            val client = typedClient(ProviderCallLog.Kind.COMFYUI) { chain ->
                val request = chain.request()
                val body = when {
                    request.url.encodedPath.endsWith("/history/pid-1") -> {
                        historyCalls++
                        if (historyCalls < 3) "{}"
                        else """{"pid-1":{"status":{"status_str":"success","completed":true},"outputs":{"9":{"images":[{"filename":"a.png","subfolder":"","type":"output"}]}}}}"""
                    }
                    else -> """{"prompt_id":"pid-1"}"""
                }
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            client.newCall(
                Request.Builder().url("http://comfy.test/prompt").post("{}".toRequestBody("application/json".toMediaType())).build(),
            ).execute().use { it.body!!.string() }
            repeat(3) {
                client.newCall(Request.Builder().url("http://comfy.test/history/pid-1").get().build())
                    .execute().use { it.body!!.string() }
            }

            val entries = ProviderCallLog.recent()
            assertEquals("only submit + final history should be logged", 2, entries.size)
            assertTrue(entries.all { it.kind == ProviderCallLog.Kind.COMFYUI })
            assertTrue(entries.last().url.endsWith("/history/pid-1"))
        } finally {
            ProviderCallLog.install(null, null, null)
        }
    }

    @Test
    fun `persisted log keeps the last 50 entries with details and reloads them`() = runBlocking {
        val store = tempStore()
        ProviderCallLog.install(null, null, store)
        ProviderCallLog.clear()
        ProviderCallLog.setDetailEnabled(true)
        try {
            val client = typedClient(ProviderCallLog.Kind.API) { chain ->
                val body = """{"choices":[{"message":{"content":"reply-${chain.request().url.queryParameter("i")}"}}]}"""
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            repeat(55) { i ->
                client.newCall(
                    Request.Builder()
                        .url("https://api.test/v1/chat/completions?i=$i")
                        .post("""{"i":$i}""".toRequestBody("application/json".toMediaType()))
                        .build(),
                ).execute().use { it.body!!.string() }
            }
            ProviderCallLog.flushPersistForTest()
            assertTrue("store file should exist", store.exists())
            assertTrue("memory buffer caps at 50", ProviderCallLog.recent().size == 50)

            // 模拟重启：清掉内存后从同一文件重新安装加载
            ProviderCallLog.install(null, null, store)
            val loaded = ProviderCallLog.recent()
            assertEquals(50, loaded.size)
            assertTrue(loaded.first().url.endsWith("i=5"))
            assertTrue(loaded.last().url.endsWith("i=54"))
            assertTrue(loaded.all { it.kind == ProviderCallLog.Kind.API })
            val detail = loaded.last().detail
            assertNotNull("details should persist and reload", detail)
            assertTrue(detail!!.complete)
            assertTrue(detail.request!!.contains("\"i\": 54"))
            assertTrue(detail.response!!.contains("reply-54"))

            ProviderCallLog.clear()
            assertFalse("clear must remove the local store", store.exists())
            assertTrue(ProviderCallLog.recent().isEmpty())
        } finally {
            ProviderCallLog.setDetailEnabled(false)
            ProviderCallLog.install(null, null, null)
            store.delete()
        }
    }
}
