package ai.dashlink.sdk

import android.content.Context
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.BufferedInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Minimal loopback HTTP/1.1 server for unit tests (no com.sun classes on the Android test classpath). */
internal class TinyHttpServer {
    data class Recorded(val method: String, val path: String, val headers: Map<String, String>, val body: String)
    data class Reply(
        val status: Int,
        val body: String,
        val headers: Map<String, String> = emptyMap(),
        val dropConnection: Boolean = false,
    )

    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val pool = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
    val requests = CopyOnWriteArrayList<Recorded>()
    val replies = CopyOnWriteArrayList<Reply>()
    val port: Int get() = socket.localPort

    fun start() {
        pool.execute {
            while (!socket.isClosed) {
                val client = try {
                    socket.accept()
                } catch (_: IOException) {
                    break
                }
                pool.execute { serve(client) }
            }
        }
    }

    fun stop() {
        socket.close()
        pool.shutdownNow()
    }

    private fun serve(client: Socket) {
        client.use { s ->
            try {
                val input = BufferedInputStream(s.getInputStream())
                val headerText = StringBuilder()
                var state = 0
                while (state < 4) {
                    val b = input.read()
                    if (b < 0) return
                    headerText.append(b.toChar())
                    state = when {
                        (state == 0 || state == 2) && b == '\r'.code -> state + 1
                        (state == 1 || state == 3) && b == '\n'.code -> state + 1
                        b == '\r'.code -> 1
                        else -> 0
                    }
                }
                val lines = headerText.toString().split("\r\n").filter { it.isNotEmpty() }
                val requestLine = lines.first().split(" ")
                val headers = lines.drop(1).associate {
                    it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim()
                }
                val length = headers["content-length"]?.toIntOrNull() ?: 0
                val bodyBytes = ByteArray(length)
                var read = 0
                while (read < length) {
                    val n = input.read(bodyBytes, read, length - read)
                    if (n < 0) break
                    read += n
                }
                requests.add(Recorded(requestLine[0], requestLine[1], headers, String(bodyBytes, StandardCharsets.UTF_8)))
                val index = requests.size - 1
                val reply = if (replies.isEmpty()) {
                    Reply(200, """{"url":"https://brand.dshl.in/Ab12Cd","back_half":"Ab12Cd","domain":"brand.dshl.in","reused":false}""")
                } else {
                    replies[minOf(index, replies.size - 1)]
                }
                if (reply.dropConnection) return
                val bytes = reply.body.toByteArray(StandardCharsets.UTF_8)
                val head = StringBuilder("HTTP/1.1 ${reply.status} X\r\n")
                head.append("Content-Type: application/json\r\n")
                head.append("Content-Length: ${bytes.size}\r\n")
                head.append("Connection: close\r\n")
                reply.headers.forEach { (k, v) -> head.append("$k: $v\r\n") }
                head.append("\r\n")
                s.getOutputStream().apply {
                    write(head.toString().toByteArray(StandardCharsets.ISO_8859_1))
                    write(bytes)
                    flush()
                }
            } catch (_: IOException) {
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
class CreateLinkTest {
    private lateinit var context: Context
    private lateinit var server: TinyHttpServer
    private val sleeps = CopyOnWriteArrayList<Long>()
    private val apiKey = "dlk_sdk_g4SecretKey0123456789"
    private val requests get() = server.requests
    private val replies get() = server.replies

    private val okBody =
        """{"url":"https://brand.dshl.in/Ab12Cd","back_half":"Ab12Cd","domain":"brand.dshl.in","reused":false}"""

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        Dashlink.resetForTests()
        sleeps.clear()
        server = TinyHttpServer()
        server.start()
        Dashlink.setApiBaseUrl("http://127.0.0.1:${server.port}")
        CreateLinkClient.sleeper = { ms -> sleeps.add(ms) }
        Dashlink.configure(context, apiKey)
    }

    @After
    fun tearDown() {
        server.stop()
        Dashlink.resetForTests()
    }

    private fun errorBody(code: String, message: String = "msg") =
        """{"error":{"code":"$code","message":"$message"}}"""

    private fun call(options: CreateLinkOptions = CreateLinkOptions("https://example.com/p/42")): Pair<CreatedLink?, Exception?> {
        val latch = CountDownLatch(1)
        var link: CreatedLink? = null
        var error: Exception? = null
        Dashlink.getInstance(context).createLink(options)
            .addOnSuccessListener { link = it; latch.countDown() }
            .addOnFailureListener { error = it; latch.countDown() }
        assertTrue("createLink timed out", latch.await(60, TimeUnit.SECONDS))
        return link to error
    }

    private fun failWith(status: Int, code: String, headers: Map<String, String> = emptyMap()): DashlinkCreateLinkException {
        replies.add(TinyHttpServer.Reply(status, errorBody(code), headers))
        val (link, error) = call()
        assertNull(link)
        assertTrue("expected DashlinkCreateLinkException, got $error", error is DashlinkCreateLinkException)
        val e = error as DashlinkCreateLinkException
        assertEquals(status, e.statusCode)
        assertEquals(code, e.code)
        return e
    }

    // ---- Serialization ----

    @Test
    fun serializesAllFieldsInSnakeCase() {
        val json = JSONObject(
            CreateLinkClient.serializeRequest(
                CreateLinkOptions(
                    destinationUrl = "https://example.com/p/42",
                    templateId = "TPL-0001",
                    deepLinkValue = "product/42",
                    params = mapOf("promo" to "SPRING"),
                    utmSource = "app",
                    utmMedium = "share",
                    utmCampaign = "invite",
                    utmTerm = "t",
                    utmContent = "c",
                    backHalf = "spring42",
                    title = "Product 42",
                    dedupeKey = "user-123:product-42",
                    expiresInSeconds = 3600,
                ),
            ),
        )
        assertEquals("https://example.com/p/42", json.getString("destination_url"))
        assertEquals("TPL-0001", json.getString("template_id"))
        assertEquals("product/42", json.getString("deep_link_value"))
        assertEquals("SPRING", json.getJSONObject("params").getString("promo"))
        val utm = json.getJSONObject("utm")
        assertEquals("app", utm.getString("source"))
        assertEquals("share", utm.getString("medium"))
        assertEquals("invite", utm.getString("campaign"))
        assertEquals("t", utm.getString("term"))
        assertEquals("c", utm.getString("content"))
        assertEquals("spring42", json.getString("back_half"))
        assertEquals("Product 42", json.getString("title"))
        assertEquals("user-123:product-42", json.getString("dedupe_key"))
        assertEquals(3600L, json.getLong("expires_in_seconds"))
    }

    @Test
    fun omitsNullOrBlankOptionalFieldsAndEmptyContainers() {
        val json = JSONObject(CreateLinkClient.serializeRequest(CreateLinkOptions("", title = "  ")))
        assertEquals(0, json.length())
        val minimal = JSONObject(CreateLinkClient.serializeRequest(CreateLinkOptions("https://example.com")))
        assertEquals(1, minimal.length())
        assertTrue(minimal.has("destination_url"))
    }

    @Test
    fun omitsDestinationUrlWhenOmittedWithTemplateId() {
        val options = CreateLinkOptions(templateId = "dlt_123")
        assertNull(options.destinationUrl)
        val json = JSONObject(CreateLinkClient.serializeRequest(options))
        assertFalse(json.has("destination_url"))
        assertEquals("dlt_123", json.getString("template_id"))
        assertEquals(1, json.length())
    }

    @Test
    fun omitsDestinationUrlWhenExplicitlyNullWithTemplateId() {
        val options = CreateLinkOptions(destinationUrl = null, templateId = "dlt_123")
        assertNull(options.destinationUrl)
        val json = JSONObject(CreateLinkClient.serializeRequest(options))
        assertFalse(json.has("destination_url"))
        assertEquals("dlt_123", json.getString("template_id"))
        assertEquals(1, json.length())
    }

    @Test
    fun omitsBlankOrWhitespaceDestinationUrlAndKeepsNonBlankValues() {
        for (blank in listOf("", "   ")) {
            val json = JSONObject(CreateLinkClient.serializeRequest(CreateLinkOptions(blank, templateId = "dlt_123")))
            assertFalse(json.has("destination_url"))
        }
        // Non-blank values are sent as-is (even if invalid); the server rejects them with invalid_destination.
        val explicit = JSONObject(CreateLinkClient.serializeRequest(CreateLinkOptions("https://example.com/p/42")))
        assertEquals("https://example.com/p/42", explicit.getString("destination_url"))
        val invalid = JSONObject(CreateLinkClient.serializeRequest(CreateLinkOptions("not a url")))
        assertEquals("not a url", invalid.getString("destination_url"))
    }

    // ---- Request wiring ----

    @Test
    fun sendsPostWithApiKeyHeaderJsonBodyAndUuidIdempotencyKey() {
        val (link, error) = call(CreateLinkOptions("https://example.com/p/42", title = "Product 42"))
        assertNull(error)
        assertNotNull(link)
        assertEquals(1, requests.size)
        val r = requests[0]
        assertEquals("POST", r.method)
        assertEquals("/api/v1/sdk/create_link", r.path)
        assertEquals(apiKey, r.headers["x-api-key"])
        assertTrue(r.headers["content-type"].orEmpty().startsWith("application/json"))
        val idem = r.headers["idempotency-key"]
        assertNotNull(idem)
        assertEquals(idem, UUID.fromString(idem).toString())
        val body = JSONObject(r.body)
        assertEquals("https://example.com/p/42", body.getString("destination_url"))
        assertEquals("Product 42", body.getString("title"))
    }

    @Test
    fun parses200Success() {
        val (link, error) = call()
        assertNull(error)
        assertEquals(CreatedLink("https://brand.dshl.in/Ab12Cd", "Ab12Cd", "brand.dshl.in", false), link)
    }

    @Test
    fun parses201SuccessAndReusedTrue() {
        replies.add(
            TinyHttpServer.Reply(201, """{"url":"https://brand.dshl.in/Zz99Yy","back_half":"Zz99Yy","domain":"brand.dshl.in","reused":true}"""),
        )
        val (link, error) = call()
        assertNull(error)
        assertEquals(CreatedLink("https://brand.dshl.in/Zz99Yy", "Zz99Yy", "brand.dshl.in", true), link)
    }

    @Test
    fun dedupeHitReturnsReusedTrue() {
        replies.add(TinyHttpServer.Reply(200, okBody.replace("\"reused\":false", "\"reused\":true")))
        val (link, _) = call()
        assertEquals(true, link?.reused)
    }

    // ---- Error mapping ----

    @Test fun maps401Unauthorized() { failWith(401, "unauthorized"); assertEquals(1, requests.size) }

    @Test fun maps402QuotaExceeded() { failWith(402, "quota_exceeded"); assertEquals(1, requests.size) }

    @Test fun maps403ScopeMissing() { failWith(403, "scope_missing") }

    @Test fun maps403CreateDisabled() { failWith(403, "sdk_create_disabled") }

    @Test fun maps403KeyOwnerInvalid() { failWith(403, "key_owner_invalid") }

    @Test fun maps403SubscriptionRequired() { failWith(403, "subscription_required") }

    @Test fun maps422AllowListEmpty() { failWith(422, "allow_list_empty") }

    @Test fun maps422DomainNotAllowed() { failWith(422, "domain_not_allowed") }

    @Test fun maps422InvalidDestination() { failWith(422, "invalid_destination") }

    @Test fun maps422TemplateNotFound() { failWith(422, "template_not_found") }

    @Test fun maps422BackHalfTaken() { failWith(422, "back_half_taken") }

    @Test fun maps422DeepLinkDataInvalid() { failWith(422, "deep_link_data_invalid") }

    @Test
    fun maps429RateLimitedWithRetryAfterSeconds() {
        val e = failWith(429, "rate_limited", mapOf("Retry-After" to "37"))
        assertEquals(37L, e.retryAfterSeconds)
        assertEquals(1, requests.size)
    }

    @Test
    fun maps429DailyCapExceededWithRetryAfterSeconds() {
        val e = failWith(429, "daily_cap_exceeded", mapOf("Retry-After" to "12345"))
        assertEquals(12345L, e.retryAfterSeconds)
    }

    @Test
    fun retryAfterMissingOrNonNumericIsNull() {
        assertNull(failWith(429, "rate_limited").retryAfterSeconds)
        replies.clear(); requests.clear()
        assertNull(failWith(429, "rate_limited", mapOf("Retry-After" to "Wed, 21 Oct 2026 07:28:00 GMT")).retryAfterSeconds)
        assertNull(CreateLinkClient.parseRetryAfterSeconds("-1"))
    }

    @Test
    fun fallsBackToStatusCodeWhenBodyHasNoErrorCode() {
        replies.add(TinyHttpServer.Reply(401, "<html>proxy</html>"))
        val (_, error) = call()
        assertEquals("unauthorized", (error as DashlinkCreateLinkException).code)
        assertEquals(1, requests.size)
    }

    @Test
    fun createLinkExceptionIsADashlinkException() {
        val e = failWith(403, "scope_missing")
        assertTrue(DashlinkException::class.java.isInstance(e))
        assertTrue(e.message.orEmpty().contains("scope_missing"))
    }

    // ---- Retries (AC-G4-12, AC-G4-14) ----

    @Test
    fun retries5xxAtMostTwiceAndReusesSameIdempotencyKey() {
        replies.add(TinyHttpServer.Reply(503, errorBody("internal_error")))
        replies.add(TinyHttpServer.Reply(500, errorBody("internal_error")))
        replies.add(TinyHttpServer.Reply(200, okBody))
        val (link, error) = call()
        assertNull(error)
        assertNotNull(link)
        assertEquals(3, requests.size)
        val keys = requests.map { it.headers["idempotency-key"] }.toSet()
        assertEquals(1, keys.size)
        assertEquals(listOf(1_000L, 3_000L), sleeps.toList())
    }

    @Test
    fun singleRetryBefore5xxRecoveryWaitsOneSecond() {
        replies.add(TinyHttpServer.Reply(503, errorBody("internal_error")))
        replies.add(TinyHttpServer.Reply(200, okBody))
        val (link, error) = call()
        assertNull(error)
        assertNotNull(link)
        assertEquals(2, requests.size)
        assertEquals(1, requests.map { it.headers["idempotency-key"] }.toSet().size)
        assertEquals(listOf(1_000L), sleeps.toList())
    }

    @Test
    fun persistent5xxStopsAfterThreeAttemptsAndSurfacesServerError() {
        replies.add(TinyHttpServer.Reply(500, errorBody("internal_error")))
        val (_, error) = call()
        assertEquals(3, requests.size)
        val e = error as DashlinkCreateLinkException
        assertEquals("internal_error", e.code)
        assertEquals(500, e.statusCode)
    }

    @Test
    fun separateCallsUseDifferentIdempotencyKeys() {
        call()
        call()
        assertEquals(2, requests.size)
        assertNotEquals(requests[0].headers["idempotency-key"], requests[1].headers["idempotency-key"])
    }

    @Test
    fun connectionRefusedFailsWithNetworkAfterAtMostTwoRetries() {
        val port = server.port
        server.stop()
        Thread.sleep(100)
        Dashlink.setApiBaseUrl("http://127.0.0.1:$port")
        val (link, error) = call()
        assertNull(link)
        val e = error as DashlinkCreateLinkException
        assertEquals("network", e.code)
        assertNull(e.statusCode)
        assertEquals(listOf(1_000L, 3_000L), sleeps.toList())
    }

    @Test
    fun droppedConnectionFailsWithNetworkAfterAtMostTwoRetries() {
        replies.add(TinyHttpServer.Reply(200, "", dropConnection = true))
        val (_, error) = call()
        assertEquals("network", (error as DashlinkCreateLinkException).code)
        assertEquals(3, requests.size)
        assertEquals(listOf(1_000L, 3_000L), sleeps.toList())
        assertEquals(1, requests.map { it.headers["idempotency-key"] }.toSet().size)
    }

    // ---- Base URL ----

    @Test
    fun defaultApiBaseUrlIsProductionAndOverrideIsValidated() {
        Dashlink.resetForTests()
        assertEquals("https://api.dashlink.ai", CreateLinkClient.apiBaseUrl)
        Dashlink.setApiBaseUrl("https://stagingapi.dashlink.ai/")
        assertEquals("https://stagingapi.dashlink.ai", CreateLinkClient.apiBaseUrl)
        var threw = false
        try {
            Dashlink.setApiBaseUrl("not a url")
        } catch (e: DashlinkException) {
            threw = true
        }
        assertTrue(threw)
    }

    // ---- Logging / masking ----

    @Test
    fun logsNeverContainApiKeyOrResponseBody() {
        val lines = Collections.synchronizedList(mutableListOf<String>())
        Dashlink.enableLogging(LogLevel.DEBUG)
        Dashlink.setLogHandler { _, msg -> lines.add(msg) }

        call()
        replies.add(TinyHttpServer.Reply(403, errorBody("scope_missing", "SECRET_BODY_MARKER")))
        call()
        assertTrue(DashlinkLogger.flushHandlerForTests())

        assertTrue(lines.isNotEmpty())
        assertFalse(lines.any { it.contains(apiKey) })
        assertFalse(lines.any { it.contains("g4SecretKey") })
        assertFalse(lines.any { it.contains("SECRET_BODY_MARKER") })
        assertTrue(lines.any { it.contains("createLink finish: status=200") })
        assertTrue(lines.any { it.contains("status=403 code=scope_missing") })
    }

    @Test
    fun resolveFailureLogsOnlyStatusAndExceptionType() {
        // N1: ResolveClient puts up to 200 chars of the error body into the exception
        // message; resolve failure logs must carry only HTTP status + exception type.
        // Resolve targets the link host on port 80, which a loopback test server cannot
        // bind, so check the logging contract in the source plus an end-to-end failure.
        val httpError = DashlinkHttpException(502, "JSON resolve failed HTTP 502: <html>PROXY_BODY_MARKER</html>")
        assertTrue(httpError.message.orEmpty().contains("PROXY_BODY_MARKER"))
        val source = java.io.File("src/main/java/ai/dashlink/sdk/Dashlink.kt").takeIf { it.exists() }
            ?: java.io.File("library/src/main/java/ai/dashlink/sdk/Dashlink.kt")
        val text = source.readText()
        val typeSuffix = "error=\${e.javaClass.simpleName}"
        val messageSuffix = "error=\${e.message}"
        assertTrue(source.path, text.split(typeSuffix).size - 1 >= 2)
        assertFalse(text.contains("status=\$status " + messageSuffix))

        // End-to-end: a failing resolve logs the exception type only.
        val lines = Collections.synchronizedList(mutableListOf<String>())
        Dashlink.enableLogging(LogLevel.DEBUG)
        Dashlink.setLogHandler { _, msg -> lines.add(msg) }
        val latch = CountDownLatch(1)
        var failure: Exception? = null
        Dashlink.getInstance(context).setDynamicLinkHosts(listOf("127.0.0.1")).getDynamicLink(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("http://127.0.0.1/Ab12Cd")),
        ).addOnSuccessListener { latch.countDown() }.addOnFailureListener { failure = it; latch.countDown() }
        assertTrue(latch.await(60, TimeUnit.SECONDS))
        assertTrue(DashlinkLogger.flushHandlerForTests())
        val failureLines = lines.filter { it.startsWith("resolve retry") || (it.startsWith("resolve finish") && it.contains(" error=")) }
        if (failure != null) {
            assertTrue("expected resolve failure logs: $lines", failureLines.isNotEmpty())
        }
        assertTrue("$failureLines", failureLines.all { line ->
            val err = line.substringAfter(" error=")
            err.isNotEmpty() && err.all { c -> c.isLetterOrDigit() || c == '_' }
        })
    }

    @Test
    fun keyMaskUsesIosStyleSuffix() {
        assertEquals("dlk_sdk_g4Se***", DashlinkLogger.maskApiKey(apiKey))
    }
}
